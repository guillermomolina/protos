# Protos Filesystem v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-10-05

This document is the primary normative owner of File opening, filesystem authority, and Path semantics.

The modular I/O specification consists of `IO_CORE.md`, `BYTE_IO.md`, `TEXT_IO.md`, `FILESYSTEM.md`, and `PROCESS_IO.md`. Legacy section numbers from `IO_CORE.md` and the applicable sibling I/O module are intentionally retained so historical citations remain understandable. Normative ownership now belongs to these modules; the former monolithic file is removed by revision 326.

## 18. File Open Semantics

`File` means an already-open file resource. `Path` represents a filesystem path value. `Filesystem` represents authority over a filesystem namespace.

The fundamental open operation is:

```text
filesystem.open(path, read: true, write: false, create: false, createNew: false, truncate: false)
    -> Future<File>
```

Core v0.1 does not use opaque mode strings such as `"r"`, `"w"`, `"a"`, or `"r+"` as its normative semantic model.

Open configuration has separate dimensions:

```text
access:
    read
    write
    read + write

creation:
    existing
    create
    createNew

initial content:
    preserve
    truncate
```

Core v0.1 defines no append open option, append mode, or other write-placement dimension. Every writable standard `File` uses the positioned write semantics of section 18.2.1.

### 18.0 Public open surface

The portable public surface is the single D241-B signature `filesystem.open(path, read: true, write: false, create: false, createNew: false, truncate: false)`. `path` is the first parameter. The five option parameters `read`, `write`, `create`, `createNew`, and `truncate` are all optional, with exactly those defaults; they are ordinary D237 parameters and may also be bound positionally after `path`. `filesystem.open(path)` therefore means read access, existing target, and preserved content. There is no public options object: a value supplied positionally in the second position binds `read`, and is subject to the Boolean rule below like any other value.

Argument association follows D237. An unknown label or a positional/named collision for the same parameter is the ordinary generic association Error raised before `open` is entered; it produces no Future and performs no filesystem work. Surplus positional values follow ordinary Closure parameter binding (`CALLABLES.md`): they are evaluated and ignored.

Each correctly bound option value must be exactly canonical `true` or `false`. A non-Boolean value (for example `1`, `null`, a String, or an object) is invalid. The tuple is: access from `read`/`write`; creation is `createNew` when true, otherwise `create` when true, otherwise `existing`; initial content is `truncate` when true, otherwise `preserve`. `create` plus `createNew` is invalid, in addition to the combination rules below.

After argument association, `open` captures the five bound Boolean values as one internal tuple exactly once during invocation, before any namespace or backend operation. No getter/callback protocol is invoked. An Error while evaluating an argument expression propagates before `open` is invoked.

After successful association, an invalid Path-domain argument, a non-Boolean option value, or an invalid captured combination fails the returned Future with a fresh `InvalidIOArgument` under `IO_CORE.md`, before namespace/backend effects.


`filesystem.open` captures the complete semantic open configuration at invocation time, before the operation may remain pending, wait for another operation, or begin host/backend I/O. The captured configuration consists of the access, creation, and initial-content choices defined above.

Later mutation of an ordinary object, collection, builder, or other library value that was used to compute the option arguments cannot change the configuration of an already-invoked open. Each open invocation captures its own configuration independently.

This is a semantic value capture, not a requirement to materialize a particular internal configuration object. An implementation or standard library may use immutable option values, builders, compact flags, copy-on-write state, or another representation. It must not impose a hidden caller-visible borrow/freeze/"do not mutate until the Future completes" rule merely to keep an open's configuration stable.

Capturing the configuration does not itself commit any filesystem effect and does not by itself prevent cancellation. The ordinary open commitment rules below still determine when creation, truncation, or File-result custody makes cancellation impossible.

Validation of access/creation/initial-content combinations is performed against that captured configuration. A later mutation of the value originally used to express the options cannot turn an invalid captured open into a valid one, change a valid captured open into a destructive one, alter its access rights, or otherwise change its eventual File capability shape.

At least read or write access is required.

Truncate requires write access.

`create` and `createNew` are mutually exclusive choices.

Write access alone does not imply create or truncate.

Invalid combinations fail open.

Validation of the captured standard open-configuration tuple is a preflight semantic step. After ordinary argument evaluation has supplied the `Filesystem`, `Path`, and captured open configuration required by the invocation, the access/creation/initial-content combination is validated before that open performs filesystem namespace resolution, resource selection/acquisition, creation, truncation, or other host/backend I/O for the target.

If that captured combination is invalid under the standard rules above, the `filesystem.open` Future fails for invalid open configuration without exercising filesystem authority against the supplied Path and without producing any namespace, content, cursor, resource-acquisition, or other target effect. In particular, an implementation must not discover missing read/write access, read-only truncate, or another standard-invalid combination only after it has looked up, created, opened, or modified the target.

Because this validity decision depends only on the already-captured semantic configuration, implementations may and normally will return an already-failed Future. The standard asynchronous API is preserved: this rule does not introduce a separate synchronous exception path for an otherwise well-formed `filesystem.open` invocation merely because its captured option combination is invalid.

This preflight rule establishes deterministic precedence over target-dependent filesystem outcomes for a valid `Path` value. For example, an invalid captured configuration fails as invalid configuration rather than sometimes reporting target absence, target existence, permission/confinement failure, or another backend/path outcome according to whether an implementation happened to resolve the Path before validating its options.

The rule does not require every valid configuration to be supportable by every backend. A configuration may be semantically valid yet later fail because the selected resource/backend cannot provide a required standard capability or invariant. Such support/resource failures occur under the ordinary open, confinement, acquisition, cancellation, and commitment rules; they are distinct from the configuration tuple being invalid in the first place.

Likewise, this rule does not redefine ordinary language-level receiver/argument validation needed to establish that the invocation has usable `Filesystem`, `Path`, and option-expression values at all. It only fixes the first filesystem-domain step once the semantic open configuration has been captured: validate the tuple before touching the target namespace/resource.

Standard-invalid open configurations therefore fail through the open Future before target namespace/resource work begins; invalid options can never create, truncate, acquire, or otherwise affect the supplied filesystem target.

Multiple `filesystem.open` invocations do not form one ordered namespace-operation stream merely because they use the same `Filesystem` capability, equal `Path` values, or one Actor invokes them sequentially without awaiting an earlier Future. `Filesystem` carries namespace authority; it is not a mutable sequence cursor whose independent acquisitions are implicitly serialized in caller invocation order.

Accordingly, after two valid open operations have both been invoked and remain simultaneously pending, Protos does not define which operation reaches its own namespace selection/commitment point first unless another normative dependency already establishes that order. This remains true when the opens use equal Paths and their effects can interact, such as `createNew` racing `existing`, two `createNew` operations, or an open with `truncate` racing another acquisition.

Each open still individually obeys its race-free selection, creation, confinement, stable-resource-binding, cancellation, and commitment rules. Once one open commits a namespace/content effect, another open that reaches its selection point later observes the namespace/resource state then applicable under the Filesystem/backend semantics. Protos does not permit an implementation to rewrite an already-selected File merely to manufacture caller-order serialization afterward.

A program that requires one open's terminal result or committed effects to precede a later acquisition establishes that dependency through ordinary Protos sequencing: it waits for the first operation's Future to reach the required terminal outcome before invoking the dependent open, or uses a future explicit higher-level protocol whose normative contract supplies the needed ordering. Merely retaining both Futures or invoking both calls from one Actor without such a dependency does not establish it.

An implementation may internally serialize some or all opens for a backend when doing so cannot change outcomes allowed by this rule, but that queueing policy is not portable Protos ordering. Conversely, implementations may perform independent opens concurrently, batch them, or use backend-native asynchronous acquisition. No global Filesystem lock, per-Path queue, or same-Actor namespace FIFO is required solely by the standard `open` protocol.

This rule concerns ordering among distinct open operations. It does not weaken the stable ordering domains of a `File` after acquisition or any stronger future Filesystem operation that explicitly defines its own transaction/order domain.

Standard Filesystem opens are independent asynchronous acquisitions: same Filesystem, same Path, or same-Actor invocation does not by itself order their namespace selection/commitment points; dependencies must be established explicitly.

### 18.1 Creation

`existing` is one race-free select-and-open operation at the Filesystem/backend semantic boundary. At that selection point the target must exist; if it is absent, open fails. If it exists, the operation selects that resource and acquires the File binding as one semantic operation.

The standard operation must not expose an implementation gap between a separate existence/metadata probe and acquisition in which a competing namespace change can produce behavior belonging to two different namespace states. In particular, a successful preliminary probe does not reserve the target, and an implementation must not claim that the probed resource was selected if the actual acquisition selected a replacement instead.

This guarantee does not impose a predetermined winner among genuinely concurrent namespace operations. Another authorized operation may create, remove, rename, replace, or redirect the target before this open's selection point; the namespace state at the selection point determines whether `existing` fails or which authorized resource it selects. Once selection succeeds, the stable File-resource binding rules apply immediately, so later namespace changes do not retarget the returned File or any truncate-on-open effect belonging to this open.

An implementation may realize `existing` with one backend primitive or with a race-safe/emulated resolution-and-acquisition mechanism. Any helper probes may be used only when their intermediate results are not promoted into Protos-visible selection state. If the backend cannot provide or emulate one confined select-and-open result under concurrent namespace change, it must fail rather than expose an uncertain standard `File` binding.

Standard `existing` selects and opens one existing authorized resource as a single race-free semantic acquisition; helper existence probes do not reserve identity or split resource selection across namespace states.

`create` is one race-free open-or-create selection at the Filesystem/backend semantic boundary. At that selection point, if the target exists, the operation selects and opens that existing resource; if the target is absent, the operation creates and selects the new resource. The standard operation must not expose an implementation gap between an existence probe and acquisition/creation in which a competing namespace change can turn an otherwise valid `create` into a spurious already-exists/not-found outcome or cause it to acquire a resource different from the one selected by its own open-or-create decision.

This guarantee does not impose a predetermined winner among genuinely concurrent namespace operations. Another authorized operation may create, remove, rename, or replace the target before the `create` operation's selection point, and that namespace state may determine which resource this open selects. Once this open has selected its resource, the stable File-resource binding rules apply: later namespace changes do not retarget the resulting File or any truncate-on-open effect belonging to this open.

An implementation may realize `create` with one backend primitive or by emulation, but any emulation must preserve the same race-free semantic result. In particular, a probe-then-exclusive-create sequence must recover from a concurrent creator by selecting the then-existing target when that is the result a single standard open-or-create operation requires, rather than leaking the helper primitive's race as a Protos-visible failure. If a backend cannot provide or emulate this invariant while also preserving Filesystem confinement, it must not expose standard `create` semantics for that resource.

`createNew` creates a new target and fails if the target already exists. The existence check and creation are one race-free/atomic creation operation at the backend's semantic boundary.

Whenever standard `create` selects the absent-target branch, and whenever standard `createNew` succeeds, the newly created file resource begins with logical byte size zero and contains no octets at the creation commitment point. This empty-content state is part of the standard file-creation semantic result, not a host-selected default.

The rule is independent of `initial content: preserve` versus `truncate`. `preserve` has no pre-creation content to preserve on a newly created resource, so the created resource is empty. `truncate` likewise finds the newly created resource already at logical size zero and introduces no additional destructive content effect or commitment merely to re-establish zero size.

Creation emptiness is a logical content guarantee rather than a physical allocation rule. A backend may create a sparse object, lazy object, copy-on-write object, virtual file, remote resource, or other representation without eagerly materializing an empty byte buffer, provided that the resource's Protos-visible initial byte sequence is exactly empty.

The empty state is established at this open's creation commitment point. It is not a promise that the resource remains empty until the open Future resolves or until some later observer examines it: independently authorized writes or other backend changes may occur afterward according to the existing cross-capability, namespace, and resource-visibility semantics. Such later changes do not retroactively alter the content state that this creation operation itself established.

If creation commits and the open later fails before returning a `File`, the ordinary no-compensating-rollback rule still applies: the operation does not delete the created target merely because later acquisition work failed. The created resource was established empty by this operation, although independent authorized activity may subsequently change it.

A backend whose primitive for creating the standard file resource necessarily exposes non-empty implementation-selected initial content, inherited template bytes, residual storage contents, or another non-empty default must clear/emulate that state before creation can commit as a standard Protos creation. If it cannot do so while preserving the required race-free creation, confinement, and commitment semantics, it must not expose that operation as standard `create`/`createNew`.

A standard newly created File resource therefore starts as an empty logical byte sequence of size zero; host/backend creation defaults cannot supply portable initial content.

Standard `create` is an atomic/race-free open-or-create selection, not a portable existence-check-then-create recipe; concurrent namespace changes may determine the selected state before the selection point, but implementation helper races must not become observable results.

### 18.2 Truncate-on-open

Writable open with `truncate` establishes initial file size zero as part of open.

Read-only plus truncate is invalid.

The truncate-on-open content effect is indivisible at the Protos semantic boundary. For an already-existing selected resource whose size/content would actually change, that open either has not yet committed any truncate-attributable content change, or it has established the complete requested truncation to logical size zero. A standard open must not expose a failed or cancelled truncate-on-open whose own aftermath is an intermediate nonzero truncation merely because a backend performed resizing in several steps.

Before the complete zero-size effect has committed, cancellation or an open failure attributable to the truncate attempt leaves the selected resource's content and size unchanged by that truncate-on-open operation. An implementation may use tentative backend work only when it can restore, virtualize, defer publication, or otherwise prevent a partial resize from becoming the failed/cancelled open's observable effect.

Once the selected existing resource has been completely truncated to size zero, that content effect is an irreversible open commitment under section 18.5. Cancellation can no longer win. The open may still fail later for another reason, but the open performs no compensating restoration of the discarded content.

If the selected resource was already size zero, the truncate request is a successful content no-op and creates no additional irreversible content commitment merely by checking or confirming that state. If `create` or `createNew` creates a new empty resource, creation remains the relevant namespace commitment; requesting `truncate` does not invent a second destructive effect when the newly created resource already has size zero.

This failure-atomicity concerns only content change attributable to the truncate-on-open operation. It does not freeze the selected resource against independently authorized writes, truncations, or other backend changes. Such independent activity may make a later observer see nonzero size even after this open's complete zero-size effect occurred, according to the existing cross-capability/backend ordering and visibility rules.

Support for this open-time invariant does not require the returned File to expose `Truncatable`. A backend may have a race-safe/atomic open-with-truncate primitive or may emulate the invariant specifically during acquisition. If it cannot provide or emulate the all-or-zero truncate-on-open effect while preserving the other standard open guarantees, it must reject that standard open configuration rather than expose an implementation-dependent partial destructive failure.

Standard truncate-on-open is therefore failure-atomic with respect to its own content effect: before commitment it contributes no truncation, at commitment it establishes complete logical size zero, and a later open failure does not roll that committed effect back.

### 18.2.1 Positioned File writes

For a writable standard `File`, each `ByteWritable.write(bytes)` starts at that File's logical sequence position applicable when the operation reaches its ordered evaluation point. Let that starting position be `p` and let the captured write sequence have length `N`.

The write replaces existing file octets beginning at `p`; it does not insert bytes and shift later file content. If the operation contributes a prefix of length `k` under the ordinary `ByteWritable` success/failure rules, its own byte contribution occupies exactly offsets `p` through `p + k - 1`, in source order. For `k > 0`, the File's logical position after that operation is `p + k`, whether the Future ultimately succeeds or fails. For `k = 0`, the logical position is unchanged.

If contributed bytes extend beyond the file size applicable to the write, the file grows as necessary to include the last contributed byte. If `p` is greater than that file size when the first byte of this operation is contributed, every newly created logical octet between the former EOF and `p` reads as zero. Those zero-valued gap octets are part of the file-growth effect required to place this operation's first contributed byte; they are not bytes from the captured write sequence and do not increase `k`.

A positioned write that contributes zero bytes does not grow the file or create a gap merely because its logical position is beyond EOF. In particular, cancellation or failure with `k = 0` preserves both the logical position and the file size/content effects attributable to that write. An implementation that tentatively extends, allocates, seeks, or materializes backend storage before the first contributed byte must reconcile that work so a zero-contribution outcome does not expose such tentative growth.

If a committed write fails and the File backend cannot establish the exact contributed prefix `k`, its logical position is **indeterminate**, not known to remain at `p` or to advance by any guessed amount. The mathematical post-write position is still `p + k`, but Protos does not expose `k`. While indeterminate, `position()`, `read(...)`, `write(...)` and `seekBy(...)` fail with `IOError` without starting a new position-dependent backend effect. This state does not undo already committed bytes, close the File, create a new public Future state, or authorize replay of the failed write.

A valid `seek(absolutePosition)` can restore a known position by completing its ordinary failure-atomic absolute seek; successful `seekToEnd()` likewise restores a known position when the end can be determined. An unsuccessful or cancelled recovery seek leaves the position indeterminate. Position-independent `size()`, `truncate(...)` and `sync()` remain available according to their existing capabilities and operation contracts, as does `close()`. A write failure with a proven prefix `k`, including proven `k = 0`, retains the exact ordinary `p + k` rule rather than entering the indeterminate state. Independent backend mutations and other File capabilities are not granted a new ordering or recovery guarantee by this rule.

The zero-gap rule is logical file content, not a requirement to physically allocate or write every intervening octet. Sparse allocation, holes, extents, virtual zero ranges, explicit zero filling, or another backend representation are all permitted when reads and size observations produce the specified result. A backend that cannot provide or emulate deterministic zero-valued gap content must not expose that resource as a standard positioned File whose writes may extend beyond EOF.

Independent operations through separately opened File capabilities, external actors/processes, or backend agents remain governed by the existing cross-capability/backend semantics. This rule does not create a new cross-File ordering or atomicity domain. In particular, such independently authorized changes may alter file size or content before or after this write's own placement/effects according to the backend contract; they do not change which offsets are attributable to this write's contiguous contributed prefix once its starting logical position has been established.

For operations ordered on the same logical File, the ordinary sequence-state domain applies: a later position-sensitive operation starts from the post-write logical position and sequence aftermath defined above, including the permitted prefix and any required zero-valued gap created by that prefix.

A standard positioned File write overwrites from the File's current logical position, advances that position by exactly its contributed prefix, grows the file when necessary, and exposes deterministic zero-valued logical gap octets when placement begins beyond EOF.

### 18.3 No append mode; initial logical position

Standard `filesystem.open` has no append option or append mode. A writable standard `File` never selects its write placement from the current file end independently of its logical position; every write follows section 18.2.1.

Where a `File` exposes `ByteSeekable`, a program may invoke `seekToEnd()` and then `write(bytes)`. That is an ordinary composition of two operations on one logical receiver: `seekToEnd()` sets the File's logical position to the end applicable when it is evaluated, and the later write is an ordinary positioned write starting at the File's logical position applicable at its own ordered evaluation point. The composition does not re-select the file end at write time, is not atomic, and establishes no placement coordination, non-overlap, or non-interleaving guarantee with writes through other `File` capabilities, aliases, external writers, or backend agents selecting the same resource. Those interactions remain governed by section 18.4.

Every successful standard `File` open whose read/write behavior uses a logical sequence position establishes that position as zero before the `File` result commits. This is independent of `existing`/`create`/`createNew` and `preserve`/`truncate` choices.

The zero position is a Protos logical-position guarantee, not a requirement that the backend's native cursor already has that value. An implementation may use positional I/O, a virtual cursor, a native handle whose cursor is initialized differently, or another representation, but the first position-sensitive Protos operation must observe the same state as if the File's logical position had begun at zero.

Likewise, truncate-on-open establishing file size zero does not create a distinct initial-position rule: the returned File's logical position is zero because every standard positioned File begins there, not because truncation happened to make EOF zero.

A backend or host adapter that cannot provide or emulate this initial logical-position state must not expose a standard File whose operations depend on that position while leaking an implementation-selected starting cursor.

A newly opened standard File begins at logical byte position zero whenever it has position-sensitive read/write behavior.

Writes invoked on the same receiver still preserve their required invocation ordering.

### 18.4 File resource identity and capabilities by mode

A successful `filesystem.open` binds the returned `File` to the concrete filesystem resource selected by that open operation. The `Path` used to open it is not a continuing lookup instruction and is not the identity of the returned `File`.

After successful open, subsequent namespace changes do not retarget the `File`. Renaming, removing, replacing, relinking, or otherwise changing the directory entry used to reach an already-open resource does not make that `File` begin referring to the newly named or newly created resource. Operations on the `File` continue to apply to the resource selected by the successful open, subject to that resource's own backend semantics and to independently authorized changes to that resource's contents.

Conversely, opening the same `Path` again is a new resource-acquisition operation. The resulting `File` is a distinct capability with its own lifecycle and, when applicable, its own logical sequence position. Two `File` values obtained by separate successful opens are not required to share a cursor, buffering state, lifecycle, shutdown state, or I/O ordering domain merely because their opens used equal `Path` values.

Two separately opened `File` capabilities may nevertheless refer to the same underlying resource according to the Filesystem's namespace semantics, including through aliases such as hard links or other backend-equivalent names. Such aliasing does not merge the Protos `File` objects or create a new global ordering domain.

When separately opened `File` capabilities refer to the same underlying resource, Protos preserves each capability's own logical ordering and lifecycle independently, but does not define a relative ordering, atomicity, visibility latency, or byte-level non-interleaving guarantee between those distinct logical receivers unless a stronger concrete protocol explicitly provides one. An implementation may therefore use independent native operations, shared backend state, locking, or another mechanism, provided that each File's own observable contract remains satisfied.

In particular, Protos does not make two successful opens of one resource behave like two handles to one Protos logical receiver merely because the host reports a common inode, file identifier, object, or equivalent identity. A write through one File may become observable through another according to the underlying Filesystem's resource semantics, but the timing and ordering of such cross-capability observation are not elevated into a portable Protos guarantee by File identity alone.

Observable interactions between independently opened capabilities are therefore governed by the resource/backend semantics and the Protos ordering rules for each logical receiver, not by `Path` equality.

For a readable standard `File`, EOF is evaluated against the represented file resource at each ordered read evaluation point; observing `null` does not permanently latch that File at EOF while the resource can still change. If the File's current logical position is at or beyond the then-current file size, that read returns `null` and does not advance the logical position. If a later independently authorized change grows or otherwise changes the same represented resource so that readable octets then exist at that unchanged logical position, a later read on this File may return those octets without requiring an intervening seek.

The same rule applies whether the resource growth came through another standard File capability, another authorized Process/host agent, or another backend mechanism whose effects are visible under the Filesystem's resource semantics. Protos does not add a new ordering or visibility guarantee for when such an independent change becomes observable; it only defines the result once that changed resource state is the state applicable to the later File read.

Conversely, merely observing EOF does not make a pending File read wait for hypothetical future growth. A read evaluated at a state where its logical position is at or beyond current EOF completes with `null`; following growth is considered only by a later read operation. This keeps regular-file EOF distinct from stream readiness and avoids turning ordinary File reads into implicit tail/follow operations.

This File rule does not alter a `TextReader` wrapper's stronger text-stream lifecycle. A TextReader that has itself committed its standardized permanent text EOF remains at text EOF according to section 14/16 even if its separately accessible underlying File later grows; Core v0.1 defines no TextReader reset/reopen operation. Programs that need to observe later file growth use the raw File/byte capability or construct a new text-reading layer under the ordinary authority/lifecycle rules.

A readable File therefore treats EOF as a point-in-sequence-state observation, not as permanent closure of a mutable file resource: later visible growth past the File's unchanged logical position can make a subsequent read return data.

If the backend cannot maintain a stable binding from the successful open to the selected resource for the lifetime of the returned `File`, or cannot otherwise emulate the required stable-resource semantics, it must not expose that resource as the standard `File` capability merely because the host API returned a handle-like value.

This rule does not require exposing a portable numeric inode, file ID, handle, descriptor, or other host identity token. Resource identity is a semantic property of the open `File` capability and remains distinct from portable `Path` equality.

Open mode determines the access capabilities that a successful standard `File` must expose; backend semantics determine which orthogonal optional file capabilities can additionally be exposed honestly.

A successful File open binds the File to the selected resource rather than to a continuing Path lookup; later namespace changes do not retarget it, while separate opens remain separate capabilities even when they select the same underlying resource.
Separate File capabilities that alias one underlying resource retain independent Protos ordering/lifecycle domains; cross-capability ordering, visibility latency, and atomicity are not portable guarantees unless a stronger protocol provides them.

A readable File exposes `ByteReadable` and `Closable`.

A writable File exposes `ByteWritable` and `Closable`.

A read/write File exposes both `ByteReadable` and `ByteWritable`, plus `Closable`.

`ByteSeekable` is additionally exposed only when the backend can provide or emulate the standard logical-position and failure-atomic seek contract.

`ByteSized` is additionally exposed only when the backend can provide the standard current-size query semantics for that file resource.

`Truncatable` is additionally exposed only for a writable File whose backend can provide or emulate the standard failure-atomic truncate contract. Support for truncate-on-open does not by itself imply that the returned File can support later `Truncatable.truncate` operations.

`Syncable` is additionally exposed when the backend provides the required durability semantics.

Thus open access mode is a lower bound on the File's access authority, not a promise that every backend implements every orthogonal random-access/size/truncate/durability protocol. The capability set of the returned File must remain stable for that File's lifetime; an implementation does not add or remove these Traits merely because a particular invocation would succeed or fail at the current moment.

This rule is the concrete `File` specialization of the general capability principle in section 13: a concrete object exposes only protocols it can correctly implement. It also means that a backend must not satisfy section 18.4 by exposing a protocol whose normative guarantees it cannot meet and then failing every operation merely because a host API has weaker semantics.

A raw File is not required to expose `Flushable`.

### 18.5 Open commitment, cancellation, and resource custody

`filesystem.open` follows the general I/O commitment rule, but its commitment boundary depends on which requested open effects are observable.

An open may resolve to `cancelled` only while both of the following remain true:

- no portable filesystem namespace/content effect required by that open has become observable; and
- no successful `File` result has committed.

For an open that would only acquire an existing file with preserved content, acquiring an implementation/native handle is not by itself a portable Protos filesystem effect. Cancellation may therefore still win before the `File` result commits, provided the implementation can dispose of every internally acquired resource without exposing a `File`.

If `create` or `createNew` actually creates a previously absent target, creation is an irreversible open commitment. If `truncate` changes an existing target to size zero, that content change is an irreversible open commitment. Once either effect can be observed through the Filesystem capability, cancellation cannot make the open Future `cancelled` as though the target had remained unchanged.

A committed open may subsequently fail before producing a `File`. Such failure does not perform compensating rollback of portable effects already committed by that open. In particular, the open operation itself does not delete a target that it already created and does not restore content that it already truncated.

This rule constrains only compensating action performed by the failed open. It does not guarantee that a later observer will still find the created target present or the file still empty: independent Actors, external processes, or backend activity may subsequently rename, remove, replace, truncate, or write the target according to their own authority and ordering.

If an open reaches `failed` or `cancelled` without returning a `File`, no undisclosed live `File` resource is transferred to the program. Any native or backend resource acquired internally remains under implementation custody and must be released before that terminal result. If cancellation cannot satisfy that cleanup obligation, cancellation does not win; the operation continues to a non-cancelled terminal outcome.

When open resolves successfully, custody of the resulting resource is represented by the returned `File`, whose subsequent lifecycle is governed by `Closable`.

Host effects not otherwise exposed by the Filesystem capability, such as platform-specific metadata side effects outside the portable model, do not create additional Protos commitment boundaries merely because a particular native `open` primitive happens to have them.


---
## 20. Filesystem Authority and Path

`Path`, `Filesystem`, and `File` are distinct concepts.

`Path` is a non-authoritative value describing a path according to filesystem-path semantics.

Possessing a `Path` grants no filesystem access.

`Filesystem` is a capability representing authority over a filesystem namespace.

Possessing a `File` grants access only through the capabilities exposed by that already-open resource.

> Knowing a Path does not grant filesystem access. Filesystem authority is carried by a Filesystem capability.

`Filesystem` is not a required Core-prelude binding and has no standard public constructor: authority cannot be manufactured by ordinary code. A Process host may provision zero or more filesystem capabilities according to policy. The Root bootstrap path is owned by `PROCESS_IO.md`; imported modules obtain Filesystem authority only when ordinary code explicitly passes a capability. Multiple capabilities may expose different bases, subtrees, virtual namespaces, or restrictions. A Filesystem itself derives no other Filesystem; a host may separately grant the `hostPaths` capability of §20.6, whose only authority is to do so.

`Path` is a standardized path value rather than merely an alias for `String`. Core v0.1 defines no special path literal syntax. `Path` is a standard frozen-prelude factory/prototype binding because it carries no filesystem authority.

The portable construction protocol is `Path.relative()` for the empty Path and `path.child(name)` to append one normal component. `child(name)` requires a String other than `""`, `"."`, or `".."`; it appends exactly that String as one component. Slash, backslash, colon, drive/UNC syntax, normalization, and host separators inside `name` acquire no structural meaning. No implicit String-to-Path coercion exists. All these operations are synchronous, immutable value construction and access no Filesystem.

Core defines no rooted Path, no parent (upward) component, and no `parentComponent()` selector. `path.parent()` remains the ordinary structural reflection operation defined by `semantics/OBJECT_MODEL.md` and reports the receiver's immutable delegation parent; a Path does not specialize or overload it to mean filesystem traversal.

Every Filesystem defines the namespace/root/base used to interpret paths supplied to it.

Protos does not require mutable Process-global current-working-directory state. Path interpretation belongs to the Filesystem capability: every Path is interpreted relative to the interpreting Filesystem's explicitly provisioned authority/base. Derived Filesystem capabilities may use different bases without mutating other Actors' path interpretation.

### 20.1 Filesystem authority confinement

A `Filesystem` operation must resolve every supplied `Path` entirely within the authority represented by that `Filesystem` capability.

Path syntax or backend name-resolution behavior cannot enlarge that authority. In particular, symbolic links, reparse points, aliases, mount/redirection mechanisms, or other backend indirections must not cause an operation to access a resource outside the capability's authorized namespace.

A relative path is resolved from the Filesystem's configured base, but successful resolution may move only within that same authorized namespace. If resolving a path would cross the Filesystem authority boundary, the operation fails. Protos does not silently reinterpret an escaping path as ambient host access, does not fall back to a Process-global current directory, and does not obtain broader authority merely because the host API used internally would permit it.

Confinement applies to the complete resolution operation, not only to lexical preprocessing of `.` or `..`. An implementation must remain confined in the presence of backend indirections and concurrent namespace changes. If it cannot establish that the requested resolution stays within authority because of a race or backend limitation, the operation fails rather than proceeding with uncertain authority. Under an ordinary controlled-namespace authorization (below), the concurrent changes excluded by its host preconditions are outside what the implementation must detect; every other requirement of this section still applies.

This rule does not require host ancestry to define the namespace. A virtual, mounted, remote, or otherwise mediated Filesystem may deliberately include resources that are not descendants of one host directory. The invariant is capability authority: every resource reached by resolution must belong to the namespace that the `Filesystem` is authorized to expose.

Path normalization, component/equality rules, and host-native path conversion remain separate questions; none of them may weaken this authority boundary.

**Ordinary controlled-namespace authorization.** A host, directly or through a `hostPaths` grant (§20.6), may explicitly authorize an ordinary physical namespace: one selected root directory of a host provider together with the descendants reachable from it through exact components. This is an explicit capability grant; it creates no ambient Filesystem access, and every operation still maps each semantic Path component to exactly one native name, selects the resource it acts on through the authorized provider, and obeys the existing atomicity and commitment requirements. No operation bypasses that provider. Such an authorization is valid only under host preconditions that hold for the lifetime of the grant:

- the selected root and its external ancestor bindings remain stable;
- authorized mount bindings remain stable;
- no actor, whether guest code, the host, an overlapping grant or an external process, introduces or rebinds a traversed symbolic link, junction, device, pseudo-resource or other incompatible resource during a dependent operation;
- no traversed directory is moved across the authority boundary while a dependent operation resolves or commits;
- where classifying a final name as a regular file and acquiring it are separate provider operations, that name may change among absence and ordinary regular resources in the interval but is not substituted by a nonregular resource;
- analogous type-stability conditions hold for directory selection where a directory is classified and then used by a separate provider operation; and
- the host excludes unwanted mounts, aliases and pseudo filesystems from the authorized namespace.

These are environmental preconditions that the host guarantees, not facts the runtime proves (for a Filesystem located through §20.6, the program that selects the directory answers for them, including for not selecting a pseudo filesystem); the authorization is not an assertion of protection against hostile concurrent namespace manipulation, and the runtime adds no machinery to enforce them. Within them, ordinary concurrent changes to regular-file contents, replacement of a regular file by another regular file and other operations that preserve these conditions remain supported, and an already open File keeps the resource it selected. Authorized stable mounts and hardlink aliases reached through exact components belong to the selected namespace. The runtime still rejects unsafe static entries, such as link or reparse indirection on the route to the selected root, and invalid names, and never knowingly crosses its authority boundary. This authorization never downgrades a stronger grant: a provider that already guarantees confinement under concurrent namespace changes keeps that guarantee and its restrictions, and the embedding authority of `PROCESS_IO.md` is unchanged.

An ordinary controlled-namespace authorization may be read-only or writable; the distinction is fixed by the host when it provisions the grant and a read-only authorization is enforced by its provider. The standalone application grant of `PROCESS_IO.md` selects a writable ordinary controlled-namespace authorization by default (D280-P2), including when the standalone CLI grants the invocation directory without being asked for a Filesystem; it relies on exactly the host preconditions above, is not equivalent to the kernel-confined reinforced grant, and is never a fallback of it or from it. The commitment, stable File identity and acquisition requirements of §18 apply to it unchanged.

### 20.2 Portable Path value semantics

The portable semantic content of a `Path` is filesystem-independent. A Path consists of:

- one ordered sequence of normal path components.

A normal path component contains one valid Protos `String` name. The empty String, `"."`, and `".."` are not normal component names. There is no rootedness dimension and no parent component: every Path is downward from the interpreting Filesystem's base. A current-directory component is semantically redundant and is not retained in the portable value.

The empty Path (`Path.relative()`) denotes the interpreting Filesystem's configured base.

Path value equality and hash are structural and filesystem-independent: two Paths are equal exactly when they have the same ordered sequence of normal-component String values, and equal Paths have equal hashes. (D169 narrows the structure that participates in equality under D037 to this sequence.) Equality does not access a Filesystem and does not use host case folding, Unicode normalization, drive-letter rules, inode/file identity, symlink resolution, or backend aliases.

Therefore unequal Path values may resolve to the same resource in a particular Filesystem, and an equal Path value may resolve differently at different times if the authorized namespace itself changes. Resource identity and Path value equality are distinct concepts.

A Path is immutable and carries no authority. It may cross Actor boundaries according to the ordinary rules for immutable values without transferring a Filesystem capability.

Beyond `Path.relative()` and `child(name)`, display syntax, convenience parsers, and native-path conversion APIs remain outside Core v0.1. The portable relative-text parser, formatter, and component utilities of §20.2.1 are Standard Library, not Core; host-native path conversion remains unspecified. Any standardized constructor/parser that produces a portable Path must produce the semantic value described above rather than embedding the host platform's separator, drive, UNC, device-prefix, case-folding, or current-directory rules into Path identity.

When a Filesystem maps a normal component to a concrete backend, that component is one logical child name. A backend that cannot represent that name may reject the operation, but it must not reinterpret one component as multiple components, a root/prefix change, a drive/device selector, or another authority-changing native syntax. Host-native path values that require such semantics belong behind an explicitly host-specific/native boundary; `hostPaths` (§20.6) is that boundary for host path text.

Whether a concrete Filesystem treats two distinct normal names as referring to the same backend entry is a property of that Filesystem's namespace semantics. That lookup behavior does not change portable Path equality.

### 20.2.1 Standard Library Path utilities (`std:io/paths`, D276-L2-R1)

`std:io/paths` is a Standard Library module of pure Path utilities. It is not
Core: it adds no Path selector, no Prelude binding, and no change to Path
representation, construction, identity, equality, hash, reflection, Actor
transfer, confinement, or any Filesystem operation. Importing it requires no
Filesystem, Process, Entropy, Clock, or other grant. Its module surface is
exactly the eight functions below; every one is synchronous, accesses no
Filesystem, and is defined only by the portable component sequence of §20.2.

**Path arguments.** An argument documented as a Path must be a genuine Path
value produced by the Core construction protocol. Any other value, including
`null`, a non-Path primitive, a String, the `Path` prototype itself, an object
that delegates to `Path` without being a Path value, or an object that merely
provides component-like slots, signals an ordinary `Error`. `join` validates
both arguments before constructing a result.

**Exact components.** Components are opaque Strings and are preserved exactly.
Slash, backslash, colon, drive or UNC syntax, NUL, combining marks, and U+FEFF
inside a component acquire no structural meaning; no operation splits, trims,
case-folds, Unicode-normalizes, or otherwise reinterprets a component.

- `components(path)` answers a fresh open Array of the component Strings of
  `path` in order; the empty Path answers a fresh empty Array. The Array shares
  no state with `path`: mutating it never changes the Path, and each call
  answers a distinct Array.
- `parent(path)` answers `null` for the empty Path; otherwise the Path built
  from `Path.relative()` and every component of `path` except the last, so a
  one-component Path answers a Path equal to `Path.relative()`. It never
  constructs an upward component. This is library parent calculation and is
  distinct from `path.parent()`, which remains the structural reflection
  operation defined by `semantics/OBJECT_MODEL.md` and reports the delegation parent.
- `name(path)` answers `null` for the empty Path; otherwise the exact final
  component.
- `extension(path)` and `stem(path)` answer `null` for the empty Path.
  Otherwise they examine only the final component and select its last `.` that
  is neither its first nor its final character. `extension` answers the
  characters after that dot and `stem` the characters before it. When no such
  dot exists, `extension` answers `""` and `stem` the unchanged name. Thus
  `file.txt` yields `txt` and `file`; `archive.tar.gz` yields `gz` and
  `archive.tar`; `.profile`, `README`, and `file.` yield `""` and the
  unchanged name.
- `join(base, child)` answers the Path whose components are those of `base`
  followed by those of `child`. The empty Path is its identity on both sides,
  it is associative under Path equality, and neither argument is changed.
- `parse(text)` answers the Path denoted by portable relative text, defined
  below. A non-String argument or text outside that grammar signals an ordinary
  `Error`.
- `format(path)` answers the portable relative text of `path`: `""` for the
  empty Path, otherwise its components joined by `/`. A component containing
  `/`, `\`, `:`, or NUL is not representable in that text and signals an
  ordinary `Error`; it is never split, escaped, replaced, or normalized.

**Portable relative text.** The text `""` denotes `Path.relative()`. Any other
admitted text is a sequence of one or more components separated by single `/`
characters, where every component is nonempty, is neither `.` nor `..`, and
contains no `\`, `:`, or NUL. Consequently leading, trailing, and repeated
separators, absolute paths, upward traversal, current-directory components,
drive syntax, and UNC syntax are rejected. Every other Unicode scalar,
including spaces, a leading or embedded U+FEFF, supplementary scalars, and
combining marks, is preserved exactly; canonically equivalent but distinct
spellings remain distinct Paths. Parsing consults no Filesystem, has no
implicit current directory, and applies no host-native interpretation. The
grammar is deliberately narrower than the Core component domain: not every
Path is representable as portable text.

**Round trips.** For every Path whose components are all representable,
`Paths.parse(Paths.format(path)) == path`. For every admitted text,
`Paths.format(Paths.parse(text)) == text`.

Host-native path conversion, rooted or drive-relative paths, and display
syntax remain outside both Core and `std:io/paths`.

### 20.3 Atomic namespace-entry replacement and removal

Core v0.1 additionally closes the minimum namespace-mutation surface needed to
publish a completely prepared file without exposing partial target content:

```text
filesystem.replace(sourcePath, targetPath) -> Future<Filesystem>
filesystem.remove(path)                     -> Future<Filesystem>
```

Both operations are standardized asynchronous Filesystem operations. After
successful dispatch, each invocation produces its own fresh standard Future
identity under the general Future result-identity rule. On successful completion
the Future resolves to the exact Filesystem receiver.

Each supplied path must be a semantic `Path`. Invalid Path-domain arguments fail
the returned Future with a fresh `InvalidIOArgument` before namespace/backend
effects. Target absence, source absence, confinement rejection, unsupported
namespace-entry kind, lack of backend support, and other operational failures are
ordinary `IOError` outcomes unless another existing I/O rule requires a narrower
category.

The one Filesystem receiver supplies all authority for both paths. `replace`
does not combine authority from two Filesystem capabilities and does not fall
back to ambient host paths. Both paths are resolved under section 20.1
confinement. If a backend cannot prove confinement and the required atomic
transition for the selected entries, it must fail without committing the
operation.

The mutation surface selects final namespace entries directly rather than first
classifying a mutable name as an ordinary file. A source selected by `replace`
must be an existing namespace entry; its target may be absent or an existing
namespace entry. `remove` likewise requires an existing namespace entry. The
final component of every supplied Path is operated on as that entry itself:
symbolic-link, reparse, mount/redirection, directory, regular-file, and other
backend entry kinds are not followed or reinterpreted merely to make
`replace`/`remove` succeed. Intermediate resolution remains governed by the
ordinary Filesystem confinement rules.

Portable success is therefore not conditioned on a separate pre-mutation
file-kind query. A backend may fail with `IOError` when it cannot perform the
required atomic transition for the selected entry kind or source/target-kind
combination, including host restrictions on directory replacement or removal.
It must not implement such a restriction as a check-then-act sequence whose
checked final entry can be substituted before the namespace mutation. A
successful standard operation acts on the entries selected by its atomic
namespace transition; otherwise it fails without commitment.

`replace(sourcePath, targetPath)` performs one indivisible namespace transition.
At its commitment point the entry selected by `sourcePath` ceases to exist under
that source name and `targetPath` names that exact selected source resource. If a
target entry existed immediately before commitment, that target entry is
replaced in the same transition. An observer resolving the target across the
transition therefore sees either the previously selected target resource or the
source resource; it never observes an operation-created missing-target window or
partially copied target content. If the target was absent, source removal and
target appearance are still one transition rather than a remove-then-create
sequence.

If source and target resolve to the same existing namespace entry/resource at the
operation's selection point, `replace` succeeds as a namespace no-op: it does not
remove that entry merely because the two supplied Paths are distinct values or
backend aliases.

`replace` is a namespace operation, not a byte-copy protocol. It does not modify,
snapshot, flush, close, or synchronize the selected source resource's contents.
Callers that require a prepared immutable-at-publication byte state establish that
state through ordinary File sequencing before invoking `replace`. Independently
authorized writes to the selected resource remain governed by their existing File
and backend ordering semantics.

`remove(path)` performs one indivisible namespace transition in which the
selected namespace entry ceases to exist. It never recursively removes
descendants merely to make an entry removable. It does not close, cancel,
retarget, or otherwise revoke already-open `File` capabilities bound to a
resource represented by that entry. The stable selected-resource rule remains in
force: a File opened before a successful replace/remove continues to denote the
resource it selected even if the namespace entry later names another resource or
no longer exists.

For both operations, all validation and tentative backend work before commitment
must remain non-observable as a namespace mutation attributable to the operation.
If cancellation wins or the operation fails before commitment, the source and
target namespace entries remain unchanged by that operation. The atomic namespace
transition itself is the irreversible semantic commitment boundary. Once it has
committed, cancellation can no longer win and the standard operation resolves
successfully; it does not report a failed/cancelled result whose own namespace
effect is implementation-selectably old, new, or uncertain. A backend that cannot
provide a determinate committed-success versus uncommitted-failure outcome must
not expose that attempt as a conforming standard replace/remove operation.

These operations introduce no implicit Filesystem FIFO. Separate opens,
replacements, and removals remain independently progressing asynchronous
operations unless ordinary Protos sequencing or another normative dependency
orders them. When operations are genuinely concurrent, the backend may choose
which atomic selection/commitment point occurs first; once chosen, each operation
must preserve its own stable resource selection and atomic transition semantics.

Atomic namespace visibility is distinct from crash durability. Successful
`replace` or `remove` does not imply a namespace-durability barrier, and
`File.sync()` remains scoped to the selected File resource under `BYTE_IO.md`; it
does not make creation, removal, replacement, or parent-directory metadata
portable-crash-durable. Core v0.1 therefore does not promise which otherwise
valid namespace binding survives a later host/backend crash solely because a
replace/remove Future previously resolved. A future namespace-sync capability may
add such a guarantee without weakening the live atomic-visibility contract here.

The initial Filesystem namespace-mutation surface remains `open`,
namespace-entry `replace`, and namespace-entry `remove`. D046 additionally adds
the read-only `entries` observation operation in section 20.4; D171 removed the
former public `captureTree` operation from the standard protocol. Existence queries,
general metadata/stat, mkdir, general rename/move beyond the replacement
contract, symlink creation/target inspection, recursive tree removal, and richer
namespace mutation remain outside Core v0.1.

### 20.4 Capability-confined directory observation and host-provisioned captured Filesystems (D046, D171)

Core v0.1 exposes exactly one additional general read-only Filesystem operation
for code that must inspect namespace structure without acquiring ambient host
filesystem authority:

```text
filesystem.entries(path) -> Future<Array>
```

This operation does not create a standard `Directory` or `DirectoryEntry`
prototype. It extends an explicitly provisioned `Filesystem` capability and
therefore cannot be used without that authority. A backend may use an open
directory handle, secure relative descriptor, directory stream, or equivalent
resource internally, but such machinery does not become a distinct
Protos-visible Directory identity, authority or lifetime merely because the
backend uses it.

The standard Filesystem protocol has no `captureTree` operation. D171 removed
the public selector that D046 originally defined. Core v0.1 defines no guest
operation, under any selector, that captures, snapshots, clones or freezes an
arbitrary directory subtree of a Filesystem into a fresh Filesystem capability.
Stable captured trees exist in Core v0.1 only as Filesystem capabilities that a
host/runtime provisions under section 20.4.3.

#### 20.4.1 Invocation, authority, failure, and cancellation rules

`entries` accepts exactly one semantic `Path` argument.

After ordinary receiver/argument evaluation and successful dispatch, a non-Path
argument or otherwise invalid standard invocation fails the returned Future with
a fresh `InvalidIOArgument` under `IO_CORE.md`. The standard operation does not
signal a synchronous host exception for a well-formed Filesystem invocation.

Every path resolution remains completely inside the receiver Filesystem authority
under section 20.1. A backend must fail rather than perform uncertain traversal
or allow a path, symbolic/reparse indirection, mount, alias, native prefix, or
other mechanism to enlarge authority.

The final supplied path selects the directory entry itself; the operation does
**not** follow a final symbolic-link/reparse/link-style indirection in order to
turn it into a directory. Intermediate traversal remains subject to the receiver
Filesystem's ordinary confined path-resolution semantics.

If the selected final entry is absent, is not a directory, cannot be observed
under the authority, or the backend cannot provide the required standard
operation, the Future fails through the ordinary `IOError` family. The portable
surface does not add a distinct standard NotFound/NotDirectory/Unsupported
error taxonomy in this revision.

`entries` does not mutate the source namespace or source file contents and
introduces no source-side portable commitment point. Cancellation may therefore
win until the operation has reached terminal completion. Tentative host
resources from a cancelled/failed operation are not returned and carry no Protos
authority after that outcome. Actor/task termination composes with the existing
Future/I/O cancellation rules.

Separate invocations are not implicitly ordered merely because they use the same
Filesystem or Path.

#### 20.4.2 `Filesystem.entries(path)`

`filesystem.entries(path)` observes the direct children of the selected directory
without following any child entry in order to classify it.

On success it resolves with one fresh standard `Array`. Each element is one fresh
frozen ordinary object whose immediate delegation parent is the standard root
`Object` and whose local slots are exactly:

```text
name
kind
```

`name` contains the exact semantic `String` spelling of one stored direct-child
name. The implementation performs no case folding, normalization, path cleanup,
separator translation, percent/URI decoding, or locale transformation before
returning it.

A returned name represents exactly one Path component. It is never empty and is
never the synthetic names `.` or `..`. A backend entry whose name cannot be
represented as one semantic Path component must make the operation fail rather
than normalize, split, rename, omit, or substitute that entry.

`kind` contains exactly one of these semantic String values:

```text
"regular"
"directory"
"link"
"other"
```

The categories mean:

- `"regular"` — a non-directory, non-link ordinary file-like resource whose
  content may be acquired through standard File semantics when that backend and
  authority support the requested open;
- `"directory"` — a namespace container that may itself be selected for
  `entries`;
- `"link"` — a namespace indirection entry, including a symbolic-link,
  junction/reparse-style traversal indirection, or equivalent backend entry
  whose traversal may select a different namespace target;
- `"other"` — a namespace entry that is neither a regular resource, directory,
  nor link indirection, including device/socket/FIFO-like or backend-specific
  special entries.

Classification is a **final-entry no-follow** observation. A link whose target is
a regular file is `"link"`, not `"regular"`; a link whose target is a directory is
`"link"`, not `"directory"`.

The descriptor is inert data, not authority. Possessing it does not grant access
to the named child, reserve that namespace entry, or make a later
`path.child(entry.name)` operation select the same resource. A caller that acts
later through the original mutable Filesystem is subject to ordinary concurrent
namespace races.

The Array order is deliberately unspecified. Portable programs that need an
order establish it themselves from descriptor data. A successful result contains
at most one descriptor for each exact direct-child name.

The successful Array is the complete finite direct-child observation produced by
that invocation. Core v0.1 deliberately does not expose a standard incremental
directory iterator, stream, cursor, callback walker, pagination token, or chunked
`entries` variant. An implementation may enumerate incrementally internally, but
`entries` resolves only with the complete Array result. A future independently
designed incremental facility may coexist with this operation without changing
its semantics.

On a mutable source Filesystem, `entries` is an observation operation rather than
a directory transaction. An entry added or removed while the operation is in
flight may or may not appear. However each returned descriptor's `name` and
`kind` belong to one no-follow observation of that named child; the implementation
must not combine the name of one selected child with the kind of another. A
backend that cannot provide a finite, non-duplicated, authority-confined result
under its namespace model fails instead.

Mutation of the returned Array by user code does not alter the Filesystem. Entry
descriptors are frozen, so their `name` and `kind` bindings cannot be rewritten
after success.

#### 20.4.3 Host-provisioned captured Filesystems

A host/runtime may provision a **captured Filesystem**: a Filesystem capability
whose namespace is one finite, immutable logical tree image captured from a
selected source directory by host/runtime machinery outside the guest-visible
protocol. Package-content custody is one such provisioning path. Provisioning is
a host/runtime act, like provisioning any other Filesystem capability under
section 20; it is not reachable through a standard guest selector.

A provisioned captured Filesystem is an ordinary standard Filesystem
capability. Guest code consumes it only through the retained standard
operations. It carries no additional guest-visible selector, and in particular
it cannot mint another Filesystem from itself or from any of its subtrees.

The captured tree presents source children as follows:

- a `"regular"` child presents its exact child name and one finite captured
  byte sequence obtained from a stable selection of that regular resource;
- a `"directory"` child presents its exact child name and recursively captured
  descendants;
- a `"link"` child presents only an opaque entry with that exact name and kind;
  capture does not follow its target;
- an `"other"` child presents only an opaque entry with that exact name and
  kind.

Host capture never escapes the selected source directory by following a child
link. For each traversed child, selection/classification and any regular-file
or directory binding used by the capture must be race-safe enough that a
concurrent replacement cannot silently turn a selected regular resource or
directory into a followed link/other authority. A host that cannot bind a
selected child without such uncertainty, or cannot finish a finite read of a
selected regular resource, does not provision the capability. Capture is not a
source transaction or global filesystem snapshot; Protos does not promise that
all captured source bytes and names coexisted at one source instant.

Once provisioned, the captured Filesystem's namespace, exact child spellings,
entry kinds, directory structure, and regular-file bytes never change for the
lifetime of that capability. Subsequent mutation or removal of the source cannot
retarget or modify the captured tree, and the capability does not retain
authority to reach uncaptured source entries.

A captured Filesystem does not expose a source host path, source directory
handle, cache/store locator, URL, backing location, or equivalent
capability-bearing implementation detail. Physical backing representation,
sharing, deduplication, spill strategy, content-addressing,
copy-on-write/versioning and reclamation are implementation choices; they are
not Protos identity and confer no ambient authority. The capability is not a
standard `Closable` receiver and transfers no programmer-managed release
obligation to guest code; backing lifetime remains host/runtime custody. Files
subsequently opened from it keep the ordinary File capability/lifecycle rules,
including `Closable` where the File contract requires it.

A captured Filesystem is permanently read-only:

- standard read/existing opens of captured regular resources may succeed;
- a semantically valid open requiring write, create, createNew or truncate
  authority fails through the ordinary I/O support/resource failure
  boundary;
- `replace` and `remove` fail and cannot mutate the captured namespace;
- `entries` observes the captured immutable namespace.

Opaque captured `"link"` and `"other"` entries remain observable through
`entries`. This revision does not require a captured Filesystem to expose a
link-target reader or to make `open`/`entries` traverse such entries; attempts to
use an unsupported opaque entry fail through ordinary I/O failure.

Relative-path interpretation of a captured Filesystem is based at the captured
directory root. The zero-component `Path.relative()` therefore selects that root
for `entries`; its direct children are addressed by appending their exact
returned `name` components through the standard Path protocol. The authority
rules of section 20 continue to apply.

Because the captured Filesystem is immutable, repeated successful `entries`
observations and regular-file reads against it observe the same namespace,
entry-kind and byte state. Result Array/descriptor object identities from
separate calls need not be reused. A host/runtime may provision several
Filesystem capabilities, including in different Actor domains, over the same
captured tree; each is a distinct capability observing the same immutable
content.

#### 20.4.4 Stable trees and verify-then-use

`entries` intentionally does not turn a mutable namespace into a transaction and
does not reserve its returned names.

Code that needs a stable tree for hashing, indexing, compilation, packaging,
security validation, reproducibility, or another verify-then-use workflow
performs all relevant enumeration and reads against a captured Filesystem that
its host/runtime provisioned, and then uses that same captured capability after
validation.

A program must not compute a validation result by enumerating and reading one
mutable Filesystem and later treat the original Paths as though that validation
had authorized unchanged resources. A host/runtime that provisions a captured
Filesystem for verification likewise uses that same captured content after
successful verification rather than reopening the original mutable source.

D046 and D171 define a general Filesystem mechanism. They do not define package
hashes, package stores, VCS behavior, registry acquisition, archive formats, or
implicit network access. Whether Protos should later offer a guest-visible
capture facility is outside Core v0.1 and requires a new design decision.

### 20.5 Standard Library file and tree operations (`std:io/files`, D276-L2-R1)

`std:io/files` is a Standard Library module, not Core. It adds no Filesystem
selector, Prelude binding, Error category, permission flag or authority model,
and importing it acquires no Filesystem, Process or other grant. Every
operation receives each Filesystem capability and Path explicitly. Its module
surface is exactly the four whole-file operations `readAllBytes`,
`writeAllBytes`, `readAllText` and `writeAllText`, whose contracts are
unchanged, the seventeen previously selected operations of this section, and
`readBoundedBytes` and `publishBytes` (23 operations total).

**Argument admission.** A Filesystem argument must be a genuine
host-provisioned Filesystem capability and a Path argument a genuine Path
(§20.2); an object that delegates to or imitates either is not admitted.
Boolean options must be exactly `true` or `false`; `maxDepth`, `maxEntries`
and a non-null `maxBytes` must be nonnegative exact Integers. Every operation
except `publishBytes` answers a fresh Future; an inadmissible argument fails it
with a fresh `InvalidIOArgument` before any Filesystem observation or effect. As for
`writeAllBytes` and `writeAllText`, the Bytes snapshot of `writeNewBytes` and
the encoding of `writeNewText` happen synchronously, before the Future is
created, so an `EncodingError` or invalid Bytes value signals before any
effect and no default Encoding exists.

**Provider guarantees.** Beyond the Core surface, these operations require
the capability's own provider to guarantee: metadata of the exact entry
selected by no-follow resolution within its authority, distinguishing proven
absence from failure; strict regular-file reads that never follow or
substitute a final link; exclusive creation of one directory or one regular
file; and confined removal of one exact entry. Observation operations
(`readBoundedBytes`, `metadata`, the predicates, `walk`, `glob`, the source side
of `copy` and `copyTree`) require the first two; mutating operations additionally require
the others. A provider supplies these guarantees only through operations it
actually implements under its authority model: a provider that is confined
under concurrent namespace changes supplies them unconditionally, and a
genuine ordinary controlled-namespace provider (§20.1) supplies them only
under that authorization's host preconditions, and classifies an entry it
cannot establish as a known kind as uncertain, which fails. When the provider of an otherwise
admitted capability cannot guarantee a required contract, the operation fails
with a fresh `IOError` before any effect; no weaker lexical, pathname or
host-path fallback is used. A provider's ability is a property of its
implementation and is never inferred from an incidental host flag. The
kernel-confined read-write grant (§20.1) continues to provide every
guarantee, host-provisioned captured Filesystems (§20.4) continue to provide
the observation guarantees, and a host-provisioned live read-only Filesystem
over an ordinary controlled namespace may provide the observation guarantees.
A host-provisioned writable Filesystem over an ordinary controlled namespace
(for example the portable application grant of `PROCESS_IO.md`, D280-P2) may
provide every guarantee only when its provider actually implements each of
them under that authorization: exclusive creation as one exclusive provider
creation, namespace replacement as one atomic provider replacement of the
final entries (§20.3), and removal as one nonrecursive removal of the exact
final entry; an operation the provider cannot perform with its required
guarantee fails rather than being emulated. Such a provider is not a
kernel-confined grant and provides no safe-publication assurance; optional
File capabilities, including durable synchronization and descriptor-bound
timestamp mutation, are advertised only where the selected resource actually
establishes them. Other providers gain no additional guarantees. A live
read-only Filesystem gains no mutation authority.

**Bounded regular-file reading (D294-C1-R3).**
`readBoundedBytes(fs, path, maxBytes)` answers a fresh task-backed Future
resolving to fresh Bytes containing the complete contents of one strictly
selected existing regular file. `fs` must be a genuine Filesystem capability,
`path` a genuine Path, and `maxBytes` a nonnegative exact Integer, with no
default and no native-integer range restriction. All argument admission
precedes Filesystem observation or acquisition; inadmissible arguments fail
the returned Future with a fresh `InvalidIOArgument`.

The bound is inclusive: an empty file succeeds at zero and a file of exactly
`maxBytes` octets succeeds. Reads are sequential bounded chunks, with at most
one additional octet beyond the requested bound read to detect excess content.
EOF must be observed before success, including after exactly exhausting the
bound. Excess content fails with a fresh `IOError`; no partial successful
Bytes result is returned and the detection octet is never returned.

This operation requires strict-read provider guarantees, not mutation
authority. It never follows final or intermediate symbolic links, acquires
no authority and never falls back to ordinary unconstrained opening. Proven
absence (including an absent ancestor), inaccessible files, directories,
links, unsupported providers, confinement refusals and operational failures
fail with a fresh `IOError`. A failed read never means absence; callers may
use `metadata` separately to distinguish a potentially new file from an
existing entry. These separate observations are not atomic.

Every acquired File is closed. The exact acquisition Future is retained and
observed during cleanup so that a late successful acquisition is also closed.
Existing Task cancellation, Error precedence and File lifecycle rules apply:
read or excess-content failure waits for cleanup, a close failure can fail an
otherwise successful read, and cancellation cannot bypass File custody.
No stable file-content snapshot under concurrent external modification is
promised.

**Safe byte publication (D294-C1-R3).**
`publishBytes(fs, path, entropy, expectedBytes, newBytes, maxBytes)` synchronously
requires a genuine writable Filesystem, a genuine nonempty Path, a genuine
explicit Entropy capability, `expectedBytes` either null or genuine Bytes,
genuine replacement Bytes, and a nonnegative exact Integer bound. Both byte
sequences must fit the inclusive bound. Inadmissible arguments signal a fresh
`InvalidIOArgument` synchronously, before a receipt, entropy request or effect.
Both Bytes values are independently snapshotted synchronously; subsequent
mutation of either argument does not change the invocation.

It returns a fresh frozen ordinary Actor-local receipt with exactly
`completion`, a fresh task-backed Future, and `outcome`, a zero-argument local
closure returning a fresh frozen ordinary record with exactly `published`,
`stagingPath` and `cleanupError`. Initially these are false, null and null.
The outcome describes observed operation results: false while completion is
pending is not proof that publication has not committed. The receipt adds no
Future state, lifecycle or detach operation.

Writable authority alone does not establish support. The first supported
provider is the reinforced kernel-confined Linux read-write provider, with an
explicit immutable host ordinary-access-profile assurance bound to that exact
grant. Existing grant construction does not assert it; a standalone application
host may assert it explicitly for its one reinforced grant through the
application launch contract of `PROCESS_IO.md` §22. The host must establish
an ordinary POSIX access profile, absence of relevant ACL/default ACL/security
metadata or unknown restrictions, stable access metadata, and protected staging
and parent bindings throughout publication and cleanup. This assertion is not
inferred from a path, mode, native filesystem type or guest argument; the runtime
does not claim to discover or prove every host condition. An otherwise admitted
writable provider lacking the operations or assurance fails completion with
`IOError` before entropy consumption or effects, without a fallback.

Null expected Bytes selects exclusive new-target publication; an existing entry
of any kind refuses it. Non-null expected Bytes selects replacement of an
existing regular single-link file with ordinary permission bits, no special
mode bits, and owner/group equal to the staged file. The existing target must
actually open writable without creation, truncation or link following. Its
selected descriptor and pathname profiles must agree. Immediately before
publication, a strict bounded read must match the expected bytes exactly and
the target access profile is revalidated. A conflict fails before publication;
this comparison and revalidation are not compare-and-swap and do not exclude
arbitrary concurrent writers.

Staging uses one randomly named sibling directory and its exact `content`
child, each created exclusively in one attempt with initial directory mode
0700 and file mode 0600, or stricter usable verified effective owner-only access.
Creation never gains privacy after the fact. Initial directory identity is
returned with the creation result. If creation committed but that identity is
unavailable, the possible staging path remains reported and no later pathname
observation may establish cleanup ownership retroactively. Actual confined
descriptor-relative observations verify stage, parent and selected file
bindings under the host's protected-binding assurance. Device and inode retain
full identity precision; mutable link counts and sizes are not cleanup identity.
These observations alone do not prove safety against arbitrary concurrent
same-UID namespace manipulation.

Bounded sequential writes, byte comparison and cleanup policy remain ordinary
Protos composition. Replacement permissions are applied only to the selected
staged descriptor within the verified private directory and read back; the
destination is never chmodded. A new target retains verified owner-only access.
The staged File must successfully sync and close before publication. Publication
is one atomic no-clobber relative link for a new target, with source unlink a
separate later cleanup effect, or the existing atomic relative replacement for
an existing target. Every private operation retains existing I/O authority,
commitment, cancellation, revocation and custody semantics. The exact namespace
operation Future is retained, cancelled and observed on abnormal exit; it is
not replaced by a wrapper Task Future.

Observed successful commitment permanently sets `published` true before cleanup
is reported. Normal completion resolves to `fs`. A cleanup failure after commit
retains the first exact cleanup Error and possible stagingPath but still resolves
to `fs` unless the Task is cancelled. Precommit operational failure remains the
primary Error; independent cleanup diagnostics remain in the outcome. Ordinary
Task cancellation may cancel completion even when published is true. Callers
must observe terminal completion and outcome together. Cleanup removes only
proven owned staging entries, never the destination, never recursively, and
refuses missing or contradictory identity rather than guessing ownership.
There is no rollback, retry, CAS or crash-durable namespace guarantee. Forced
termination may prevent observation and cleanup; possibly retained staging must
not be described as successfully removed. Earlier Filesystem, Future and Task
semantics are unchanged.

**Metadata.** `metadata(fs, path)` answers `null` only when the entry is proven
absent, including proven absence of a necessary ancestor. Otherwise it answers
a fresh frozen ordinary object with exactly the slots `kind`, `size`,
`modifiedEpochNanoseconds` and `accessedEpochNanoseconds`. `kind` is `"regular"`, `"directory"`, `"link"` or
`"other"`, describing the entry itself: a final symbolic link is observed without
following it, and a dangling final symbolic link is a link, not an absent
entry. `size` is the nonnegative byte size of a regular file and `null` for
every other kind. Each timestamp is the exact Integer `seconds * 1000000000 + nanoseconds`
of the provider's native timestamp, which may be negative or exceed the range
of a 64-bit integer, or `null` when the provider has none; both parts of a
timestamp describe the same observation. An intermediate symbolic link or an
existing non-directory intermediate component is an operational failure.
Invalid names, denied access, confinement refusal, crossing outside the
authorized namespace, revocation, unsupported providers or observations and
uncertain or ambiguous classification fail the Future with `IOError`. None of
these failures may be reinterpreted as absence or answer `null`. An observation describes the entry selected at that
moment; a later rename does not change what was observed, and no later
operation may assume it selects the same entry.

`exists`, `isFile`, `isDirectory` and `isLink` answer canonical Booleans
computed from one `metadata` observation and propagate its failures. A link
to a directory is a link, not a directory.

**Exclusive creation.** `createDirectory(fs, path, existOk: false)` creates
exactly one directory at a non-empty `path` and answers `fs`; parents are
never created and the grant root is never created. When the name is already
occupied by an entry of any kind, it fails with `IOError` unless `existOk` is
`true` and a fresh `metadata` observation then finds an actual directory; any
other failure is never reinterpreted as an occupied name.
`createDirectories(fs, path)` applies `createDirectory` with `existOk: true` to
each non-empty component prefix of `path` in order, starting from
`Path.relative()`, and answers `fs`; for the empty Path it only requires the
root to be a directory. `writeNewBytes(fs, path, bytes)` and
`writeNewText(fs, path, text, encoding)` create a new regular file exclusively
and write the snapshot sequentially in bounded chunks, each awaited before the
next and never retried, and answer `fs`. An existing entry of any kind fails
the operation unchanged.

**Copying.** `copy(sourceFs, source, targetFs, target, maxBytes: null)` reads
the existing regular file `source` strictly and writes a regular file created
exclusively at `target`, sequentially in bounded chunks, and answers the exact
Integer number of bytes copied. A source whose content would exceed `maxBytes`
fails the operation with `IOError`; no byte beyond the budget is written.
`copyTree(sourceFs, source, targetFs, target, maxDepth: 256,
maxEntries: 1000000, maxBytes: null)` requires `source` to be a directory and,
when both capabilities are the same, rejects with `InvalidIOArgument` a
`target` equal to `source` or below it by exact components. Before any
destination effect it builds a bounded plan of the source tree, admitting only
directories and regular files and recording relative component sequences; a
link or other entry fails the plan with `IOError`. It then creates `target`
and every planned directory exclusively, parents before children, and copies
every planned regular file as by `copy` against the remaining aggregate
`maxBytes`, decreased by the bytes actually copied, and answers `targetFs`. An
existing destination is never merged. Neither operation copies metadata,
overwrites, deletes, rolls back or retries.

**Traversal.** `removeTree(fs, path, maxDepth: 256, maxEntries: 1000000)`,
`walk(fs, root, visit, maxDepth: 256, maxEntries: 1000000)` and
`glob(fs, root, pattern, maxDepth: 256, maxEntries: 1000000)` traverse with
exact Integer budgets: the root has depth zero, each directory child one more
than its parent, and the root and every encountered entry count against
`maxEntries`. An entry deeper than `maxDepth` or a count above `maxEntries`
fails the operation with `IOError`; a traversal is never silently truncated.
Only entries observed as directories are descended into, through a confined
`entries` observation of their exact Path; links and other entries are never
followed. Child Paths are built from exact listed component names. A missing
entry during traversal is a failure, not a skip.

`removeTree` refuses the grant root, removes every entry below `path` before
its directory, each exact entry through the confined `remove` of §20.3 (a link
is removed as itself), and answers `fs`. It has no force, missing-ok or
rollback mode. `walk` calls `visit(path, kind)` directly in the same Task for
the root and then every descendant in preorder and answers `fs`. Before
traversal, `visit` must satisfy the ordinary callability inspection contract
in `../semantics/CALLABLES.md`; a non-invokable argument fails with
`InvalidIOArgument`. Each visited entry is observed before invoking the
callback. `visit` must answer exactly `true` to continue or `false` to stop
at once successfully; any
other result, including a Future, fails the operation with
`InvalidIOArgument`, and an Error signalled by `visit` propagates unchanged.

`glob` answers a fresh Array of every descendant Path of the directory `root`
matched by `pattern`, each exactly once, never `root` itself, in no specified
order. `pattern` must be a nonempty String of `/`-separated components, each
nonempty and neither `.` nor `..`, without backslash, colon or NUL; any other
value fails with `InvalidIOArgument`. Inside one component `*` matches zero or
more Unicode scalars and `?` exactly one; a component that is exactly `**`
matches zero or more whole components. Every other scalar, including `[`,
`]` and a leading `.`, is literal: there are no bracket expressions, escapes,
case folding, hidden-name rules or regular expressions. Matching one component
costs at most the product of the pattern and name lengths, never exponential
backtracking, and a directory below which no remaining pattern position could
match is not read.

**Temporary entries.** `createTemporaryFile(fs, parent, entropy, prefix: "tmp-",
suffix: "")` answers a fresh Future of a frozen ordinary object containing
exactly `path`, the generated genuine Path, and `file`, the exact acquired live
writable File. `createTemporaryDirectory(fs, parent, entropy, prefix: "tmp-",
suffix: "")` answers a fresh Future of the generated Path. Both require a
genuine Filesystem, genuine parent Path, an explicitly supplied genuine Entropy
capability and genuine String fragments. Before requesting entropy or performing
any filesystem effect, they admit all arguments and require a mutable provider.
They validate the complete name shape with a placeholder of exactly 32
hexadecimal characters: it must be one portable Path component (§20.2.1).
Slash, backslash, colon and NUL in either fragment are invalid; empty fragments
are valid and no fragment is trimmed, normalized, interpreted or split.

Each invocation requests exactly 16 random bytes through `entropy.bytes(16)`,
encodes every byte as two lowercase hexadecimal characters preserving leading
zeroes, and constructs `prefix + hex + suffix` below `parent` using Path
operations. It attempts exactly one exclusive creation. Any occupied name is a
collision that fails with `IOError` without changing the existing entry; no
retry, predictable alternative or implicit parent creation occurs. Entropy
failure causes no filesystem effect. A genuine retired Entropy remains genuine
and fails through its normal operational failure contract.

These are named staging resources: neither operation guarantees private
permissions or automatic deletion. The temporary File operation retains the
exact acquisition Future until it can publish its frozen result. On abnormal
exit before ownership transfer it cancels and observes a pending acquisition
and closes an acquired or late successful File, without deleting its pathname.
Ownership transfers only after result construction and freezing, immediately
before the final non-suspending return; no further suspension or child Task is
introduced on that path. The cancellation resume boundary in
`../concurrency/FUTURES_AND_TASKS.md` remains authoritative. Successful
publication leaves the File open: the caller owns closure and explicit removal.

**Explicit timestamps.** `setTimes(file, accessedEpochNanoseconds,
modifiedEpochNanoseconds)` answers a fresh Future resolving to the exact
supplied File. The receiver must be a genuine bound writable File and both
timestamps genuine Integers; inadmissible arguments fail with a fresh
`InvalidIOArgument`. Negative values are valid. Each timestamp is decomposed
exactly into floor seconds and a nanosecond remainder in `[0, 999999999]`, so
`timestamp = seconds * 1000000000 + nanoseconds`. The entire timestamp need not
fit a signed native long; only the decomposed seconds must. An unrepresentable
seconds value fails with `IOError` before any effect, without Float conversion,
clamping or truncation.

The operation enters the existing File queue synchronously after admission and
decomposition and returns that operation's Future. It shares ordering,
commitment, cancellation, close and revocation with other File operations,
requires no known logical position and changes neither position nor contents.
It mutates the selected resource by descriptor, never by resolving its former
pathname: rename or replacement does not retarget it. Optional timestamp
support is required independently of writable authority; unsupported providers
fail before invoking a backend. There is no implicit Clock, current time,
omitted timestamp, new public Core File selector or additional authority.

The Linux confined read-write provider makes one descriptor-based native
mutation and verifies both stored timestamp pairs by `fstat` of that same
descriptor. It requires exact readback of all four components: a provider that
clamps or coarsens the values fails with `IOError` rather than claiming success.
This conservative policy may refuse precision that a coarser provider cannot
preserve; permitted precision quantization is not required. Verification is not
a transaction: mismatch or observation failure after commitment may leave
changed timestamps. Nothing is restored, retried or rolled back. Other current
providers do not support timestamp mutation.

**Partial progress and custody.** Multi-step operations are not atomic: after
a failure or cancellation, completed directory creations, written chunks,
copied files and removals remain, and nothing is rolled back, retried or
deleted by pathname. Except for a successfully published temporary File, every
File acquired by an operation is closed by it; when
cancellation or failure wins while an acquisition is pending, the operation
retains and observes that acquisition and closes a late File. These
operations observe a live namespace: they provide no tree snapshot, no stable
entry identity across observations, no alias detection across capabilities
and no transaction; concurrent namespace changes may affect later steps.

**Captured Filesystems.** A captured Filesystem (§20.4) reports the captured
byte extent of a regular file as its `size` and no timestamps, since the
capture does not preserve source timestamps; nothing of the implementation
backing is observable. It supports the observation operations and strict
reads only.

**Lexical subtree versus authority.** A Path selected below `root` is a
lexical subtree of one capability; the authority boundary is the capability
itself (§20.1). These operations never widen it: they never follow links and
never reach entries outside the capability. They descend into a mounted
directory only when it belongs to the capability's authorized namespace, as
an authorized stable mount of an ordinary controlled-namespace authorization
(§20.1) does; a provider whose own contract excludes mount crossings keeps
that restriction.

### 20.6 Host path location (`hostPaths`, D310-G)

`hostPaths` is a live capability that turns host path text into an ordinary
Filesystem and an ordinary Path. `PROCESS_IO.md` §22 owns when a host grants it.
It is not a Filesystem, has no standard prototype or constructor, and possessing
a Path, a Filesystem, `std:io/paths` or `std:io/files` does not imply it. Its
only operation is:

```text
hostPaths.locate(text, followLink: false) -> Future
```

The Future resolves to a fresh frozen object with exactly two slots:

- `filesystem`: a writable portable Filesystem, that is, an ordinary
  controlled-namespace authorization (§20.1), over one real host directory. The
  reinforced policy of `PROCESS_IO.md` never applies to it; and
- `path`: a one-component Path that names the final entry in that directory, or
  `Path.relative()` when the text has no final name.

Each invocation returns a distinct Filesystem, even for equal text. It grants
the whole directory and its descendants, not only the named entry.

**Text.** `text` is a nonempty String in the path syntax of the host. Relative
text starts at the launch directory, which is fixed before guest execution. `~`,
variables and wildcards are not expanded. Text has no final name when it is a
root, when its last component is `.` or `..`, or when it ends with a separator:
as in the host, `/etc/` means `/etc/.`. Such text must denote an existing
directory, a final link is followed, and that directory is the base of
`filesystem`.

**Resolution.** Links and `..` before the final name are resolved by the host in
order, never by removing text, so `link/..` is the parent of the link's target.
The resulting parent must be an existing directory. The final name is preserved
exactly as written. The final entry is not opened and may be absent. If it is a
link, it is not followed, unless `followLink` is `true`: then its final target
must exist and is located instead. `followLink` has no effect on an entry that
is not a link.

`locate` creates and changes nothing. It observes the host once: §§18 and 20
govern every later operation, and a link or special file that remains at `path`
is still rejected by the operations that reject it.

**Windows.** Drive-absolute and UNC paths are accepted. Drive-relative (`D:foo`)
and root-relative (`\foo`) text, the `\\?\` and `\\.\` prefixes, reserved device
names and alternate data streams are rejected.

**Failures.** Every failure of an admitted call is a failure of its Future. A
`text` that is not a String, is empty, is rejected above or cannot be
represented by the host, and a `followLink` that is not a Boolean, fail with
`InvalidIOArgument` without observing the host. A missing or inaccessible parent
or directory, or a missing target, fails with `IOError`.

**Lifetime and transfer.** `hostPaths` and the located Filesystems belong to the
Actor that received the grant. They have no transfer or delegation contract:
they cannot cross to another Actor, to isolated parallel work or to another
Process. The end of the Process revokes the capability, every located Filesystem
and their open Files.

---
## 21. URL and Path

`URL` is not a subtype of `Path`.

A URL contains URL semantics such as scheme, authority, URL path, query, and fragment. A URL path component is not a filesystem `Path` merely because both use slash-like notation on some platforms.

Core defines no conversion between URLs and Paths. `file:` URL to Path conversion, including any Filesystem-provided `pathFromURL` operation, is not part of Core Path semantics and is deferred.

Neither a Path nor a URL grants resource-access authority.

> Resource identifiers are values. Resource access is performed through capabilities.

Network-resource access therefore belongs to separately provisioned network/HTTP/etc. capabilities rather than to ambient `url.fetch()` authority.

Relative URL references follow URL resolution semantics, not Filesystem path semantics.

Core v0.1 requires no URI/URL/URN class hierarchy or special URL literal syntax.

---
