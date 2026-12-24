# Protos Networking v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-10-29

This document is the primary normative owner of portable network authority,
numeric IP-address/endpoint semantics, and the initial TCP connection/listener
capability model introduced by D047 / specification revision `0.1.388`.
D052 / specification revision `0.1.393` fixes the ordinary-object/delegation topology of
acquired live TCP resources without selecting host/backend machinery.
General byte-I/O, Future commitment/cancellation, lifecycle, and half-close
semantics remain owned by `IO_CORE.md` and `BYTE_IO.md`; Process bootstrap-local
provisioning remains owned by `PROCESS_IO.md`; Actor and P transfer boundaries
remain owned by their concurrency specifications.

## 1. Scope and governing model

Networking is capability-oriented. Knowing an address or endpoint is data and
never grants authority to communicate with it. A concrete `Network` object is a
live authority capability whose effective routing/namespace/policy domain is
selected by the host or by a future explicitly standardized derivation
facility.

The initial portable model standardizes numeric IP data and TCP. D223-A1 adds
explicit hostname-to-`IpAddress` resolution through an independently granted
`Resolver` capability (§14); it adds no hostname-based TCP acquisition.
Connect-by-name, explicit DNS record/protocol operations, Happy Eyeballs, UDP/datagrams, NetworkInterface enumeration, formal
Network-policy introspection/attenuation, TLS, QUIC, HTTP, WebSocket, Unix-domain
sockets, raw sockets, service discovery, generic socket options, and
socket-local deadline/timeout APIs are outside this revision.

`Network` owns explicit TCP acquisition, numeric endpoints, and network
authority. The optional Standard Library HTTP/1.1 single-request server
`std:http/server` is owned by `HTTP.md`. It is built only on the existing
`ByteReadable` / `ByteWritable` (and `Closable`) capabilities, which a
`TcpConnection` provides; it adds no `Network` operation and does not change TCP
authority, permissions, or transferability. The optional continuous host
`std:http/host` is likewise owned by `HTTP.md` §15: it consumes a caller-supplied
`TcpListener` and the `TcpAcceptor` delegation of §11, acquires no `Network`, and
adds no `Network` operation. The optional single-exchange client
`std:http/client` is owned by `HTTP.md` §16: it accepts an already-supplied
duplex, the application acquires any connection explicitly, for example with
`connectTcp`, and the Client performs no acquisition, resolution, or other
implicit network use; it adds no `Network` operation or implicit authority.
The optional client TLS facility `std:tls/client` is owned by `TLS.md`: it
upgrades an already-supplied duplex, takes its reference identity as data
(including a recognized `IpAddress`, §2), and adds no `Network` operation,
acquisition or implicit authority.
HTTP/2, HTTP/3, TLS beyond `TLS.md`, DNS/URL-based acquisition (§14 resolves
names only; it acquires nothing), and other
unapproved protocol extensions remain outside this revision.

No network authority is ambient by implication. Importing a module, knowing an
`IpAddress`, possessing `Process`, creating an Actor, or creating P work does not
confer a `Network` capability. Likewise, no name-resolution authority is
ambient: a `Network` capability does not confer a `Resolver` capability and a
`Resolver` capability does not confer a `Network` capability (§14.2).

## 2. `IpAddress` semantic data

An `IpAddress` is ordinary frozen Protos data. Its canonical semantic state is:

```text
version   // exactly Integer 4 or Integer 6
bits      // exact Integer address bits
```

For version 4, `bits` is in `0 .. 2^32-1`. For version 6, `bits` is in
`0 .. 2^128-1`.

D047 creates no new Core value-identity family. Two independently materialized
standard IP-address objects with the same version and bits may be structurally
equal without being identical under `===`. Standard `IpAddress` equality and
hashing depend only on version and bits and execute no network, DNS, routing, or
host-interface operation.

The address is data, not authority. It contains no hostname, resolver, native
socket address, interface index/name, route handle, Network capability, or host
resource identity.

D048 / specification revision `0.1.391` closes the bounded public
construction/recognition checkpoint. `IpAddress` is a standard frozen
factory/prototype that carries no Network authority; its public placement is
defined in section 3.1. Its canonical construction
uses ordinary polymorphic invocation:

```text
IpAddress(version, bits) -> IpAddress
```

The standard factory behavior requires the invocation receiver to be exactly the
canonical standard `IpAddress` factory/prototype and requires exactly two supplied
arguments. `version` must belong to the ordinary unbounded `Integer` family and
be exactly 4 or 6. `bits` must belong to that same ordinary unbounded `Integer`
family and must be in `0 .. 2^32-1` for version 4 or `0 .. 2^128-1` for version
6. A Float is not accepted even when finite, integral, and in range. Invalid
construction signals a fresh ordinary `Error`
synchronously and performs no DNS, routing, Network or host I/O.

Every successful invocation returns one fresh ordinary frozen object whose
immediate delegation parent is exactly the canonical standard `IpAddress`
factory/prototype and whose own local slot names are exactly `version` and
`bits`, containing the validated semantic values. These are ordinary public
member-readable data slots. Factory provenance is not itself semantic membership:
an ordinary program object constructed through the normal object/delegation/freeze
mechanisms is a recognized standard `IpAddress` exactly when it is frozen, its
immediate parent is exactly the canonical standard `IpAddress` factory/prototype,
its own local slot names are exactly `version` and `bits`, and those slot values
satisfy the same canonical numeric invariants. Extra own slots, merely transitive
ancestry, an open or closed-but-not-frozen object, or coincidental shape under a
different parent is not recognized.

The standard factory/prototype additionally exposes:

```text
IpAddress.recognizes(value) -> true | false
```

For the exact canonical receiver and exactly one supplied argument, this
predicate accepts any candidate and returns canonical `true` exactly for the
recognized standard shape above, otherwise canonical `false`. Recognition
observes the frozen state, immediate parent, exact own-slot names and required
semantic-family/range state directly; it invokes no candidate getter, callback,
equality or hashing behavior and performs no network/host operation. Invalid
receiver or arity follows the ordinary standard receiver/arity Error rule.

Standard `IpAddress` equality/hash behavior requires a recognized receiver,
compares/hashes only canonical `version` plus `bits`, and yields canonical
`false` rather than signaling merely because the other argument is not a
recognized `IpAddress`. `===` remains ordinary object identity, so independently
constructed equal addresses remain distinct identities.

## 3. `IpEndpoint` semantic data

An `IpEndpoint` is ordinary frozen Protos data whose canonical semantic state is:

```text
address   // IpAddress
port      // Integer 1..65535
```

Standard endpoint equality/hash are structural by address plus port. `===`
remains ordinary object identity. An endpoint contains no hostname, DNS result
cache, interface/scope identifier, transport-protocol tag, Network authority,
TLS identity, proxy identity, or native handle.

Port zero is not a standard `IpEndpoint` value in this initial model. Automatic
local-port selection is an acquisition request and is represented separately by
the listen request below rather than by overloading endpoint data with a verb.

D048 / specification revision `0.1.391` also closes the endpoint
construction/recognition surface. `IpEndpoint` is a standard frozen
factory/prototype carrying no Network authority, placed as defined in section
3.1, and is constructed through
ordinary invocation:

```text
IpEndpoint(address, port) -> IpEndpoint
```

The standard factory behavior requires the invocation receiver to be exactly the
canonical `IpEndpoint` factory/prototype and exactly two supplied arguments.
`address` must be a recognized standard `IpAddress` under section 2. `port` must
belong to the ordinary unbounded `Integer` family and be in `1 .. 65535`; a
Float is not accepted even when finite, integral, and in range. Invalid
construction signals a fresh ordinary `Error` synchronously
and performs no network/DNS/host effect.

Each success returns one fresh ordinary frozen object whose immediate delegation
parent is exactly canonical `IpEndpoint` and whose own local slot names are
exactly `address` and `port`. The `address` slot retains the exact supplied
recognized `IpAddress` object; `port` retains the validated Integer. Both are
ordinary public member-readable data slots.

A candidate is recognized as a standard `IpEndpoint` exactly when it is an
ordinary frozen object, its immediate parent is exactly canonical `IpEndpoint`,
its own local slots are exactly `address` and `port`, its `address` is a
recognized standard `IpAddress`, and its `port` is an ordinary unbounded Integer
in `1 .. 65535`. Factory provenance is unnecessary; extra own state,
transitive-only ancestry, mutable state or coincidental shape under another
parent is insufficient.

The standard factory/prototype exposes:

```text
IpEndpoint.recognizes(value) -> true | false
```

with the same direct, callback-free, host-effect-free recognition rule as
`IpAddress.recognizes`. Standard endpoint equality/hash requires a recognized
receiver and depends only on recognized `address` plus `port`; an unrecognized
other argument compares false and `===` remains ordinary object identity.

`IpAddress` and `IpEndpoint` are data suitable for ordinary value transfer under
the applicable Actor/P snapshot rules once their standard construction contract
is implemented. Such transfer never transfers Network routing state or
communication authority.

### 3.1 Placement of the canonical IP families

D172 places the canonical families in the Standard Library rather than in the
Core Prelude. Core requires no public Prelude binding named `IpAddress` or
`IpEndpoint`; an unqualified lookup of either name in a context that does not
itself bind it follows ordinary missing-slot semantics.

Within one Process there is exactly one canonical `IpAddress`
factory/prototype and exactly one canonical `IpEndpoint` factory/prototype,
shared by all of that Process's Actors and P work. Both are FROZEN, carry no
mutable state, and are the exact objects referred to as canonical in sections 2
and 3. They are published as:

```text
std:network/ip_addresses.IpAddress   // the canonical IpAddress
std:network/ip_endpoints.IpEndpoint  // the canonical IpEndpoint
```

The `std:network/ip_addresses` module instance contains the local slot
`IpAddress`, and the `std:network/ip_endpoints` module instance contains the
local slot `IpEndpoint`, from the creation of that module's `moduleContext`,
before its body executes (see the cache-before-execution steps in
`spec/semantics/MODULES.md`). The slot value is the canonical family itself, not
a per-instance copy or wrapper. Module instances remain Actor-local under the
ordinary module rules: for Actors `A` and `B`,
`IpAddresses@A !== IpAddresses@B`, while
`IpAddresses@A.IpAddress === IpAddresses@B.IpAddress`, and likewise for
`IpEndpoints`. Sharing is permitted because the family objects are frozen
standard objects; no module state becomes global.

The runtime's internal access to the canonical families, as used by Actor and P
value transfer and by the `Network`/`TcpConnection`/`TcpListener` operations
below, is not a Prelude binding, does not perform an implicit import, never
creates or initializes a module instance as a side effect, and confers no
`Network` authority. In particular, transferring a recognized `IpAddress` or
`IpEndpoint` produces a fresh logical copy whose immediate parent is the same
canonical family, without importing `std:network` modules in the source or the
destination.

## 4. IPv4, IPv6, and scope

IPv4 and IPv6 remain semantically distinct. Core performs no implicit
IPv4-mapped-IPv6 normalization and defines no host-default dual-stack listener
behavior. A version-6 listen request is semantically IPv6-only; a version-4
request is IPv4-only.

IPv6 routing/interface scope belongs to the `Network` authority domain rather
than to portable `IpAddress` or `IpEndpoint` identity. For an address that
requires scope, an operation may proceed only when the supplied `Network`
capability provides one unambiguous authorized interpretation. If the capability
admits multiple incompatible interpretations, the operation fails rather than
silently selecting a host interface.

A future interface/scoped-Network facility may narrow authority without changing
`IpAddress` or `IpEndpoint` representation/equality.

## 5. `Network` capability

`Network` is the standard prototype of live network-authority capabilities. A
concrete Network may represent a complete network domain, a VPC/VRF/namespace,
one interface-scoped domain, one service, one permitted destination set, or
another non-amplifying policy domain. The base portable API does not require the
policy to be enumerable as CIDRs, ports, interfaces, or a bitmask.

The effective authority of a Network never grows merely because one of its
standard operations is invoked. D047 introduces no public `NetworkPolicy`,
`permissions()`, CIDR/port introspection, generic `restrict()` primitive, or
firewall DSL. Hosts may provision already-restricted capabilities. Ordinary
Protos encapsulation may expose a narrower application mechanism around a
broader capability without granting the wrapped capability itself.

The initial TCP acquisition operations are:

```text
network.connectTcp(endpoint)
    -> Future<TcpConnection>
network.listenTcp(ipVersion: version, address: addressOrNull, port: portOrNull)
    -> Future<TcpListener>
```

`ipVersion`, `address`, and `port` are required parameters with no defaults
(§7). `address` and `port` admit an explicitly supplied `null`; an omitted
parameter is an absence, not `null`. For example,
`network.listenTcp(ipVersion: 4, address: null, port: null)` supplies all three.

After successful ordinary dispatch and argument association, argument semantic invalidity follows
the existing Future-returning I/O validation rule: the operation result is a
failed Future and no backend network effect attributable to that invalid request
occurs.

No hostname/String-to-endpoint coercion or DNS lookup is performed by either
operation. D223-A1 keeps this rule: `connectTcp` accepts only an `IpEndpoint`,
has no String overload, and never consults a `Resolver` (§14.10).

## 6. TCP connect acquisition

`connectTcp(endpoint)` accepts a concrete numeric `IpEndpoint` under the standard
recognition contract selected by D048 / specification revision `0.1.391`.
The endpoint version remains explicit.

Successful resolution transfers one fresh live `TcpConnection` capability to
the caller. The connection's logical remote endpoint equals the supplied endpoint
under standard structural endpoint equality; the logical local endpoint is the
endpoint selected within the Network authority domain for that established flow.

Cancellation of a still-acquiring Future may produce the ordinary Future
`cancelled` outcome only under the general I/O cancellation/commitment rules.
A cancelled acquisition guarantees that no `TcpConnection` capability is
transferred to the caller. It does **not** promise that no physical preparatory
network activity was externally observable; address resolution at lower host
layers, ARP/neighbor discovery, routing probes, TCP SYN traffic, or equivalent
backend preparation may already have occurred.

If backend work later obtains a live connection after the caller can no longer
receive it, producer/runtime custody must release that untransferred resource.
No late resource may be abandoned merely because the Future already terminalized.

## 7. TCP local-listen request

`listenTcp(ipVersion: …, address: …, port: …)` (D241-B) takes exactly three
parameters, which are ordinary D237 parameters and may be supplied by name in
any order or positionally in this order:

```text
ipVersion   // exactly Integer 4 or Integer 6
address     // matching-version IpAddress or canonical null
port        // Integer 1..65535 or canonical null
```

All three parameters are required, even though `address` and `port` admit
`null`: an explicitly supplied `null` is a value, never an absence. There is no
public request object; an implementation may internally assemble an admission
record from the three associated values, but that record is not the API.

Failures are separated as follows:

- an incorrect D237 association — an unknown label or a positional/named
  collision for the same parameter — is the ordinary generic association Error
  raised before the operation body is entered; it produces no Future (surplus
  positional values follow ordinary Closure binding in `CALLABLES.md`: they are
  evaluated and ignored);
- a correctly associated call in which any of the three parameters was omitted,
  or in which a supplied value is invalid, answers a failed
  `Future<InvalidIOArgument>`.

In neither case does any backend network effect attributable to the call occur.
`address` when non-null must match `ipVersion`. `address: null` means that the request supplies no single
local-address constraint beyond the requested IP version and the authority of
the supplied Network. `port: null` requests selection of an available non-zero
local port.

The ordinary values are validated and captured before acquisition effects
attributable to the request. Neither unspecified IP bit-patterns nor integer zero
are reinterpreted as acquisition commands. Host wildcard/ephemeral conventions
are backend details.

Successful resolution transfers one fresh live `TcpListener` capability.
Cancellation/late-resource custody follows the same acquisition rule as TCP
connect.

The initial portable model defines no backlog option. Implementations may use
bounded admission/queues/backpressure while preserving the observable Future,
accept, close and resource-custody contracts.

## 7.1 TCP live-resource object topology

D052 / specification revision `0.1.393` fixes the Protos-visible topology shared by the live
TCP resource families defined below.

A successfully acquired `TcpConnection` or `TcpListener` is an ordinary identity-bearing Protos
object whose structural state is `OPEN` at acquisition. Each family has one canonical standard
frozen behavior prototype in the applicable Core standard-object domain. A concrete capability's
immediate parent is exactly its family protocol prototype, and that protocol prototype's immediate
parent is exactly `Object`.

Core v0.1 requires no public Prelude binding, constructor, or global identifier named
`TcpConnection` or `TcpListener`. The family protocol prototype is nevertheless ordinary observable
Protos state when a program already possesses a live resource: ordinary `parent()` returns it and
ordinary reflection observes its local standard selectors. The prototype itself carries no TCP
resource authority.

The TcpConnection protocol prototype owns the standard local behavior selectors `read`, `write`,
`close`, `abort`, `shutdownRead`, `shutdownWrite`, `localEndpoint`, and `remoteEndpoint`. The TcpListener
protocol prototype owns `accept`, `acceptCapability`, `localPort`, and `close`. A freshly acquired concrete resource has
no mandatory local Protos slots merely to duplicate those selectors or encode backend state.
Application code may create/shadow ordinary local slots while the resource object's structural state
permits it.

Delegating from a family protocol prototype or from a concrete live capability never manufactures
TCP family membership or authority. Standard TCP behavior validates that the original receiver is an
actual acquired member of the required live-resource family before exercising family-specific state;
an ordinary descendant that only inherits lookup fails that receiver-domain check.

The nearer family-prototype `close` selector is the standard `Closable` resource lifecycle operation,
not the structural `Object.close()` transition. Successful or failed resource close does not by
itself alter the receiver's ordinary OPEN/CLOSED/FROZEN structural state. Structural mutation/freeze
and ordinary lookup/shadowing remain governed by the object model; resource lifecycle remains
governed by Core I/O.

The D047 Actor/P rule remains unchanged: concrete TCP live-resource capabilities and ordinary graphs
that reach them are not transferable under the initial contract. The authority-free family protocol
prototypes do not themselves grant network/resource authority.

D217 adds a third TCP capability family, `TcpAcceptor`, an attenuated acceptance-only capability
derived from one logical listener (§8). It follows the same topology convention: one canonical
standard frozen behavior prototype whose immediate parent is exactly `Object`, and a concrete
capability whose immediate parent is exactly that protocol prototype. Core v0.1 requires no public
constructor, global identifier, or Prelude binding named `TcpAcceptor`. The TcpAcceptor protocol
prototype owns exactly one standard TCP behavior selector, `accept`. It owns no `close`,
`localPort`, `acceptCapability`, `connectTcp`, `listenTcp`, or other listener or `Network` authority
selector.

A concrete `TcpAcceptor` is an ordinary identity-bearing Protos object whose structural state is
`OPEN` when acquired, but its acceptance authority is not its own resource: it depends on, and is
bound to, the logical listener from which it was derived. Explicit Actor delegation (§11) produces a
destination-Actor-local representation bound to the same logical listener; it never creates a
shared mutable alias of the source Actor's Protos representation.

Delegation through `Actor.spawn` transfers exclusively acceptance authority; it is not an ordinary
copy of the source `TcpAcceptor` object. Local slots that the program added to the source object are
not copied, shared, or materialized in the destination, and the source representation's `OPEN`,
`CLOSED`, or `FROZEN` structural state is not transferred. The destination Actor obtains a new
`TcpAcceptor` representation whose structural state is initially `OPEN`, whose immediate parent is
the standard TcpAcceptor protocol prototype, and which carries only the attenuated authority over the
same logical listener. Provisioning leaves the source representation intact, modifying neither its
slots nor its structural state, and introduces no mutable aliasing between the representations held
by the two Actors.

The receiver-domain rule above applies unchanged: an ordinary object that merely inherits `accept`
from the TcpAcceptor protocol prototype, or from a concrete `TcpAcceptor`, acquires no TCP authority
and fails the receiver-domain check. Because the TcpAcceptor family has no nearer `close` selector,
`acceptor.close()` resolves to the inherited structural `Object.close()` transition, which affects
only that representation's ordinary structural state; it is not a `Closable` resource close and
grants no authority to close the underlying listener.

D052 does not define stronger endpoint object-identity observations. D047 continues to require the
logical remote endpoint of an outgoing successful connection to equal the supplied endpoint under
standard structural equality. This revision does not specify whether repeated endpoint accessors
return one identity or fresh equal identities, nor whether `remoteEndpoint() === suppliedEndpoint`.

## 8. `TcpListener`

A `TcpListener` is a live identity-bearing capability and satisfies `Closable`.
Its initial operations include:

```text
listener.accept()            -> Future<TcpConnection>
listener.localPort()         -> Integer
listener.acceptCapability()  -> TcpAcceptor
```

`localPort()` is synchronous observation of the actual acquired non-zero local
port and performs no network acquisition.

The initial Core deliberately does not require a single
`listener.localEndpoint()`: a listener request with `address: null` may cover
multiple local addresses, so inventing one endpoint would misrepresent the
logical listening domain.

Multiple `accept()` Futures may be pending concurrently on one logical listener.
Core imposes no one-pending-accept restriction, no owner-thread affinity, and no
portable global acceptance order beyond the ordering actually established by
the logical listener/backend. Each successful accept transfers one fresh
`TcpConnection` capability exactly once.

Listener close/cancellation composes with the existing `Closable` lifecycle and
Future rules. No host file descriptor, selector registration, event-loop token,
carrier identity, or queue implementation becomes Protos-visible identity.

### 8.1 `TcpAcceptor` acquisition

`listener.acceptCapability()` is a synchronous authority-derivation operation.
On success it returns a fresh `TcpAcceptor` (§7.1) limited to accepting
connections on the existing logical listener of the receiver. It:

- creates no new listening socket, opens no additional port, and requires no
  second `Network.listenTcp` operation;
- does not amplify the caller's authority, which already includes accepting on
  that listener;
- does not make the original `TcpListener` transferable; and
- performs no acceptance I/O merely because the capability was acquired.

Once the listener's close cutover (`IO_CORE.md` §8) has been established, no new
operative authority can be derived: `acceptCapability()` then signals
`IOLifecycleError`.

### 8.2 `TcpAcceptor` authority

A `TcpAcceptor` may accept connections on its logical listener and may be
explicitly provisioned to compatible Actors of the same Protos Process (§11).

It cannot create listeners, initiate outgoing TCP connections, query or recover
`Network`, close the listener, change its own or the listener's permissions,
amplify the authority it received, transfer the `TcpListener`, transfer any
`TcpConnection`, or reach resources of another Process.

### 8.3 Acceptance through a `TcpAcceptor`

```text
acceptor.accept() -> Future<TcpConnection>
```

Each call returns an ordinary Future. A successful acceptance produces exactly
one fresh `TcpConnection`, delivered exclusively to the Actor that invoked that
`accept()`. The connection does not pass through any other Protos Actor; in
particular, acceptance neither creates nor transfers a connection in the Actor
that owns the original `TcpListener`.

Different Actors may hold pending acceptances simultaneously, and they may
coexist with pending `listener.accept()` Futures. All of them compete within the
one logical acceptance domain of the listener. A connection is never delivered
twice. As for `listener.accept()`, there is no predetermined global order among
acceptances issued by independent Actors, no specified fairness or
connection-distribution policy, and no semantic one-pending-accept restriction
per listener. This section imposes no scheduler or backend architecture.

### 8.4 `TcpAcceptor` lifecycle

Acceptance lifecycle reuses `IO_CORE.md` §§4 and 8 without a second acceptance
state machine and without a new Error:

- The original `TcpListener` alone retains close authority. Every `TcpAcceptor`
  representation derived from it observes the same logical close domain.
- `acceptor.accept()` always keeps its Future-returning operation contract. When
  invoked after the listener's close cutover, it returns a fresh ordinary Future
  failed with a fresh `IOLifecycleError` occurrence; it does not signal that
  Error synchronously in place of the Future, and it starts no new acceptance
  activity on the closed listener.
- A pending acceptance not yet committed when the listener is closed ends under
  the existing close rule with a fresh `IOLifecycleError`.
- An already committed acceptance keeps its ordinary result and is not reverted
  by a later close. Listener close does not retroactively close a
  `TcpConnection` that has already been delivered.
- Cancellation of an acceptance Future applies the existing commitment contract.
  Cancellation that wins before commitment prevents delivery of any connection
  to the caller.
- A physically accepted connection that cannot be delivered to its recipient
  remains in producer/runtime custody until it is safely released.
- Termination of the recipient Actor before delivery applies the ordinary
  cancellation of that Actor's pending I/O operations. Actor termination is not
  itself an implicit listener close and does not revoke connections already
  delivered.
- No cancellation, close, or termination path may produce duplicate delivery or
  abandon a resource.

## 9. `TcpConnection`

A `TcpConnection` is a live identity-bearing capability satisfying exactly the
initial portable I/O capability surface required by TCP:

```text
ByteReadable
ByteWritable
Closable
ReadShutdown
WriteShutdown
```

It does not thereby satisfy `Flushable`, `Syncable`, `ByteSeekable`, `ByteSized`,
or `Truncatable`. TCP is an ordered byte flow, so the existing byte-I/O ordering,
write contribution, cancellation, close, and half-close semantics apply without
a parallel network-stream universe.

It additionally exposes synchronous data snapshots:

```text
connection.localEndpoint()   -> IpEndpoint
connection.remoteEndpoint()  -> IpEndpoint
```

These describe the logical TCP flow presented by the Network capability. They do
not promise discovery of an underlay address, NAT predecessor, proxy client
identity, route, interface, fd/socket handle, or physical transport endpoint that
the backend does not expose as the logical flow.

A successful byte write means only the contribution guarantee already defined by
Core byte I/O; it does not imply remote-application receipt and adds no portable
`flush()` delivery promise.

### 9.1 Explicit transport abort (D270-D, D270-D1-B)

```text
connection.abort() -> Future<TcpConnection>
```

`abort` is an ordinary selector on the canonical TcpConnection behavior
prototype. It accepts exactly zero arguments and requires an authentic acquired
TcpConnection in its owning Actor domain. Invalid arity or receiver signals a
fresh ordinary `Error`, as do the other TcpConnection selectors. Neither the
authority-free prototype nor an ordinary descendant of it or of a connection
acquires transport authority through delegation. No `Abortable` protocol,
Prelude binding, constructor or public bootstrap bridge is introduced.
TcpListener, TcpAcceptor, Network and Resolver do not acquire this operation.

Invocation establishes an irreversible destructive cutover before returning
its fresh ordinary Future. It rejects later operations requiring an open
connection and initiates physical retirement without waiting for the peer to
read outstanding output. No new output-effect attempt may be admitted after
cutover, including continuation of an already committed write. An attempt
admitted before cutover must be reconciled according to its actual outcome;
neither admission nor uncertainty is proof of zero contribution. Effects
already established are never rolled back or automatically retried.

The pending-operation outcomes are:

| Established situation | Required outcome |
| --- | --- |
| Valid cancellation before cutover | Preserve `cancelled` |
| Uncommitted read | Fresh `IOLifecycleError`, zero logical consumption |
| Committed read result | Preserve that result |
| Write with no committed effect | Fresh `IOLifecycleError` |
| Committed, incomplete write | Fresh `IOError`, preserving its permitted prefix |
| Previously admitted attempt establishes the complete successful write | Preserve success, even with publication after cutover |
| Independently established failure | Preserve the applicable failure |
| Completed half-close | Preserve its outcome |
| Pending half-close whose required frontier cannot be established | Fresh `IOError` |

Physical input obtained without a committed read result may be discarded as
part of permanent transport retirement; a failed read still consumes zero
logical bytes. Earlier committed local EOF from read shutdown remains committed.
Pending half-close aftermath participates in the retirement completion barrier.

`close()` and `abort()` observe one logical retirement and one physical release.
Abort during pending close irreversibly escalates it; close during abort observes
the existing retirement. Abort after successful close succeeds without another
release. Abort after failed close, or repeated abort after failed retirement,
fails with exactly the recorded retirement Error within the same domain, without
retry. Every invocation of either selector returns a distinct Future. Cancelling
one of these Futures cannot cancel or reverse the committed retirement.
Independent operation failures use fresh Errors; followers of the same failed
retirement share its exact Error.

Retirement success resolves to exactly the receiving connection and requires
both safe physical release and complete reconciliation of required aftermath of
previously admitted operations. Initiating release, or receiving an early physical
completion while operations remain unreconciled, is insufficient. A preceding
write's failure does not alone imply retirement failure. Failed retirement never
reopens the receiver or returns release custody to the program.

Abort does not change ordinary structural OPEN/CLOSED/FROZEN state, local slots,
lookup, extraction or shadowing. Synchronous endpoint observations remain
available under their existing contracts. Authority and Actor/P transfer rules
remain unchanged. Abort guarantees neither TCP RST, remote receipt nor a
real-time completion bound. Actor termination does not imply abort; committed
retirement and explicitly authorized cleanup obey `IO_CORE.md` §4 and Process
custody obeys `PROCESS_IO.md` §28.

For example, after a 60-byte prefix of a 100-byte write, an admitted 25-byte
attempt may establish 85 bytes after cutover. The remaining 15 bytes must not
be attempted; the write fails with `IOError`. Starting that last attempt merely
because the write was committed is nonconforming. If an admitted final attempt
instead establishes all remaining 40 bytes successfully, the write succeeds;
failing it merely because publication follows abort is nonconforming. Two abort
followers and a close follower have distinct Future identities but observe the
same retirement result; fabricating separate retirement Errors or reporting
success before outstanding attempt/half-close aftermath is nonconforming.

## 10. Error portability

The initial TCP surface uses the existing portable I/O Error categories. It does
not expose POSIX errno values, Winsock status codes, Java exception classes, or
native backend types as standard Protos Error ancestry.

This does not freeze network errors forever. A future narrower network Error
category must be justified by a portable semantic distinction useful to Protos
programs, not merely by a host status-code taxonomy.

## 11. Actor, P, and distributed-runtime boundary

`Network`, `Resolver` (§14), `TcpConnection`, and `TcpListener` are live
resource capabilities and have no Actor-transfer or P-transfer contract in this initial model. Attempting
to move them through a boundary that accepts only ordinary transferable values
fails under that boundary's existing non-transferable-value rules.

D217 adds exactly one explicit delegation: a `TcpAcceptor` (§§7.1, 8.1–8.4) may
be provisioned to a new Actor as part of the initialization arguments of
`Actor.spawn`, under the existing Actor-local capability contract
(`../concurrency/ACTORS.md` §§8 and 16). The delegation:

- keeps the reference to the same logical listener and only acceptance
  authority;
- produces a resource representation specific to the destination Actor and
  shares no mutable Protos identity between Actors;
- does not share the original `TcpListener` object, transfers no existing
  connection, and grants no `Network` capability; and
- requires the destination Actor to execute within the same logical Process.

A `TcpAcceptor` is processed as a capability with its own provisioning contract,
not as an ordinary object copied by value; the resulting representation is the
one defined in §7.1. Its source local slots do not belong to the delegated
representation, and values reachable only through those slots are neither
transferred nor validated as part of the provisioned capability. An ordinary
object that holds a reference to a `TcpAcceptor` remains subject to the normal
copy and validation rules for its own graph, while the `TcpAcceptor` reference
inside that graph is processed through this delegation contract. Validation of
the values actually transferred keeps the atomicity of `Actor.spawn`. No
`TcpListener`, `TcpConnection`, or `Network` resource becomes transferable
through this exception.

Same-Process compatibility is a mandatory internal admission constraint, not a
program-visible placement option.

This revision does not extend `send()` or `request()` to carry a `TcpAcceptor`;
a payload or reply graph reaching one fails with `NonTransferableValue` as
before. That limitation is the scope of the present exception, not a permanent
prohibition: extending it requires separately resolving existing destinations,
unknown placement, and cross-Process transfer. No transfer to `Closure.parallel`,
no cross-Process transfer, no remote proxy, and no resource migration is
enabled. Every other unauthorized transfer keeps signaling
`NonTransferableValue`.

Core defines no Erlang-style active socket mode that injects TCP bytes directly
into an Actor mailbox. An Actor reads a connection using ordinary byte-I/O Future
operations and may then send application messages explicitly.

The distributed Protos runtime may use local IPC or network transports
internally. Those mechanisms do not constitute a user `Network` capability and
do not grant user networking authority. Future resource proxies/delegation must
separately define semantic identity, authority, ordering, cancellation, lifetime
and failure behavior before live networking capabilities may cross such a
boundary.

## 12. Implementation freedom and scale

The semantics do not expose or require epoll, kqueue, io_uring, IOCP, Java NIO,
Network.framework, one thread per connection, one Actor per connection, one event
loop, or any other host scheduling architecture. An implementation may use any
of them while preserving the same Future/I/O/lifecycle/authority observations.

A listener must not require a semantic single-accept bottleneck. A trivial
program that never receives Network authority pays no conceptual requirement to
create DNS caches, interface registries, event-loop objects, distributed proxies,
TLS state, UDP state, or network policy structures.

For `TcpAcceptor` (§§8.1–8.4, 11), an implementation may use NIO, epoll, kqueue,
io_uring, IOCP, or any compatible host mechanism. The contract admits multiple
pending acceptances even when a particular host API requires internal
serialization or multiplexing of accepts. Core requires neither a single thread,
nor one thread per Actor, nor one Actor per connection, nor a dedicated Protos
acceptor Actor, nor an additional Protos message per acceptance. Use of multiple
cores remains available to independent Actors; unavoidable internal contention on
the listener does not become an obligation to serialize acceptance through guest
execution. Core defines no public CPU-affinity, Process-affinity, or
thread-selection policy.

Pay-as-you-grow applies: a program that never invokes `acceptCapability()` keeps
the prior listener contract, and an implementation must not eagerly acquire TCP
delegation infrastructure when that capability is unused. No multi-Process
infrastructure is introduced.

## 13. Deferred facilities

D048 / specification revision `0.1.391` resolves the former
`IpAddress` / `IpEndpoint` construction and recognition checkpoint. The following
remain separate explicit future designs:

- connect-by-name acquisition (a `NameConnector`, `connectTcp(hostname)` or
  any String overload of `connectTcp`); D223-A1 standardizes only explicit
  name-to-address resolution (§14);
- `std:dns` record APIs, explicit DNS protocol operations, DNSSEC, DNS over
  HTTPS and DNS over TLS;
- public DNS TTL/cache APIs and search-domain expansion;
- Resolver delegation to Actors, Resolver transfer into P, and Resolver
  timeout/deadline APIs;
- Happy Eyeballs and general time/delay composition;
- UDP/datagram operations and truncation/size rules;
- public NetworkInterface discovery/selection;
- formal transferable Network attenuation/policy algebra;
- TLS beyond the `TLS.md` client facility, QUIC, HTTP beyond the `HTTP.md`
  Server, Host, and Client facilities, and
  WebSocket;
- Unix-domain/raw sockets;
- service discovery;
- generic socket options and socket-local deadlines/timeouts; and
- a stronger `===` identity relation among TcpConnection endpoint observations or the
  original outgoing acquisition endpoint.

## 14. Explicit name resolution: `Resolver` (D223-A1)

D223-A1 standardizes explicit hostname-to-`IpAddress` resolution. It does not
introduce hostname-based TCP connection acquisition (§14.10).

### 14.1 Module placement

The optional Standard Library module `std:network/resolvers` exports exactly
two members:

```text
Resolver          // authority-free protocol prototype
ResolutionError   // ordinary Standard Library Error subtype (§14.7)
```

`Resolver` is an ordinary frozen direct child of `Object`. It is the protocol
prototype of every concrete Resolver capability and carries no authority:
importing the module, reading `Resolver`, delegating to it, or invoking its
operations on any object other than a host-provisioned capability grants no
name-resolution authority. Neither member is a public Prelude binding, and the
module publishes no authority-bearing singleton (`../semantics/MODULES.md`).

### 14.2 Authority

A concrete Resolver capability is a live host-provisioned object that delegates
to `Resolver` and carries its authority outside the ordinary Protos object
graph; it exposes no authority through guest-visible slots.

A Resolver capability is independently granted. It is not derived from
`Network` or `Process`, is not granted by importing a module, is not installed
globally, is not implied by any host socket permission, is not implicitly
transferred to Actors, cannot be transferred into P, and is not available
through any ambient service locator. Only an independent host grant may install it,
as the bootstrap-local slot `resolver` on the RootActor initial
`moduleContext` (`PROCESS_IO.md`); without that grant the slot is absent.

A `Network` capability does not imply a Resolver capability, and a Resolver
capability does not imply a `Network` capability. Resolution never amplifies
`Network` authority: knowing a resolved `IpAddress` grants nothing (§1).

### 14.3 Operations

```text
resolver.lookupAddresses(name)  -> Future<Array<IpAddress>>
resolver.close()                -> Future<Resolver>
```

`lookupAddresses` requires exactly one argument and a concrete Resolver
capability receiver. After successful ordinary dispatch, every failure —
including an invalid receiver, arity or argument — is a failed Future, never a
synchronous host exception: an invalid receiver, arity or name (§14.4) fails
with a fresh `InvalidIOArgument`; use after the Resolver's close has been
committed fails with a fresh `IOLifecycleError`. No backend name-service effect
attributable to an invalid request occurs.

### 14.4 Name admission

The argument must be a semantic Protos `String`. It is admitted only when it is
a DNS name of ASCII labels:

- every label is an ASCII NR-LDH label or a strictly valid IDNA2008 A-label;
- comparison and normalization are ASCII case-insensitive;
- the name may end with exactly one root dot;
- one-label names are permitted (unlike the TLS reference identity of
  `TLS.md` §4, which requires at least two labels);
- each label has 1 through 63 octets; and
- the whole name has at most 253 octets, excluding the optional root dot.

A label whose third and fourth octets are both `-` is admitted only when it
begins with `xn--` (after ASCII lowercasing) and is a valid A-label: its
payload is canonical RFC 3492 Punycode that decodes to a non-ASCII NFC U-label
without a leading combining mark or RFC 5891 hyphen violation, every scalar is
RFC 5892 PVALID or CONTEXTJ/CONTEXTO with its rule satisfied, and re-encoding
the decoded scalars reproduces the payload exactly. When any label of the name
contains a right-to-left scalar, every label must satisfy the RFC 5893 Bidi
Rule. These are exactly the label rules of `TLS.md` §4.

The following are rejected with `InvalidIOArgument`: non-String arguments;
Unicode U-label (non-ASCII) input; any UTS #46 mapping; malformed ACE/A-label
encodings; invalid IDNA2008 code points; unsatisfied CONTEXTJ/CONTEXTO and Bidi
cases; reserved hyphen patterns other than a valid A-label; empty labels
(including an empty name, a lone root dot, or consecutive dots); labels with a
leading or trailing hyphen; overlong labels and names; and numeric IPv4/IPv6
address text passed as a String (an admitted name that
`std:network/ip_addresses.parse` accepts as numeric address text). Numeric addresses are already represented by
`IpAddress`, so numeric-looking text is never resolved implicitly.

An admitted name is normalized to one lowercase absolute DNS name. The
resolution request never requires and never receives search-domain expansion:
a one-label name is resolved as that absolute name.

### 14.5 Resolution

A host-authorized name service may combine DNS A and AAAA records, CNAME
chains, local host-name sources, and private or split-horizon naming sources.
Resolution is name-service resolution; it does not guarantee that a literal DNS
protocol query occurred. The backend must not silently append a search domain.

Aliases discovered during resolution are never observable and never change
the original hostname that an application uses as HTTP `Host` authority or as
TLS reference identity/SNI (§14.10).

### 14.6 Result

A successful lookup resolves its Future with one fresh frozen `Array` that
contains 1 through 64 elements. Every element is a recognized canonical frozen
`IpAddress` (§2); IPv4 and IPv6 are both supported. The elements are
structurally deduplicated under `IpAddress` equality. The result carries no
TTL, DNS alias, metadata, backend handle, or authority.

Element order is advisory. It guarantees neither reachability, a preferred
address family, connection success, safe egress, nor DNSSEC validation.

A resolution that yields zero addresses fails with `ResolutionError` kind
`"noAddress"`. A resolution that yields more than 64 distinct addresses fails
atomically with kind `"limit"`; the implementation never truncates to 64 and
reports success.

### 14.7 Failure taxonomy

`ResolutionError` is an ordinary Standard Library Error subtype (a descendant of
`Error`); it is not a Core Error taxonomy member (`../semantics/ERRORS.md`).
Every failure occurrence is fresh and has one own `kind` slot whose value is
exactly one of:

| kind | meaning |
|---|---|
| `"noAddress"` | the name service reported no usable address for the name; a host adapter that cannot tell a negative answer from a transient failure reports `"noAddress"` |
| `"unavailable"` | the name service could not answer |
| `"denied"` | host security or policy refused the resolution |
| `"limit"` | a bounded backend resource or the 64-address result bound was exceeded |

Native host exceptions, operating-system error numbers, and platform-specific
resolver codes are never exposed as portable taxonomy (§10). Invalid arguments
fail with `InvalidIOArgument` and post-close use with `IOLifecycleError`
(§14.3); they are not `ResolutionError` kinds.

### 14.8 Concurrency, commitment and cancellation

Each lookup returns an ordinary operation Future (`IO_CORE.md`); it does not
create an implicit Task (`../concurrency/FUTURES_AND_TASKS.md`). Waiting with
`value()` follows the ordinary Future rules.

Name-service work is bounded: bounded host workers, a bounded waiting queue,
bounded response materialization, and bounded retained request state.
Exhausting a bound fails the lookup with kind `"limit"`. Blocking name-service
calls never execute on an Actor's guest execution; host workers never execute
guest code, create guest objects, settle guest Futures, or enter an Actor.

The outcome is published in the owning Actor execution domain. A lookup's
completion becomes committed only when its validated canonical result (or its
`ResolutionError`) is published there. Ordinary Future cancellation before that
commitment produces the ordinary `cancelled` outcome and suppresses any late
result. Cancellation does not promise to interrupt operating-system
name-resolution work already in progress; a late backend callback is discarded
safely.

### 14.9 Lifecycle and isolation

`close()` follows the `IO_CORE.md` commitment and idempotence rules: close is
committed at invocation, repeated calls on the same capability observe the same
logical outcome, and the successful Future resolves with the Resolver itself.
At close cutover, still-uncommitted lookups fail with `IOLifecycleError`;
after commitment every new lookup fails with `IOLifecycleError`; late backend
results cannot revive the capability.

Closing a Resolver does not close any `Network` capability, `TcpConnection`,
HTTP client, or TLS connection. Already-published `IpAddress` values remain
ordinary transferable data.

A Resolver is a live, non-transferable capability (§11). No mutable cache or
result state managed by the Protos implementation is shared across Resolver
authorities or Polyglot Contexts. Caching internal to the host-authorized name
service (the operating system or host runtime) is outside this guarantee, is not
exposed through the Resolver API, and confers no authority. A
Resolver granted to a Process lives at most as long as that Process; host
resources behind it are retired when the capability is closed or its
provisioning host is closed.

### 14.10 Explicit TCP composition

`network.connectTcp(IpEndpoint)` keeps its exact numeric signature (§6): no
String overload, no hostname coercion, and no implicit lookup. An application
composes resolution and connection explicitly:

```protos
originalHostname: "api.example.com"
addresses: resolver.lookupAddresses(originalHostname).value()
endpoint: IpEndpoint(addresses[0], 443)
connection: network.connectTcp(endpoint).value()
```

The Network applies its own connect authorization to the chosen endpoint
independently of how the address was obtained. The original hostname, not any
resolved address or alias, remains the TLS reference identity/SNI
(`TLS.md` §4) and the HTTP `Host` authority (`HTTP.md` §16). No Network
permission is amplified by resolution.

### 14.11 Security limitations

Resolution results are advisory host data. They are not authenticated
(no DNSSEC guarantee), are not an authorization to connect, and may name
private, loopback, or otherwise sensitive addresses. D223-A1 defines no
universal private-address rejection rule: outbound endpoint authorization
remains the independent responsibility of the `Network` policy domain.

### 14.12 Implementation freedom

The semantics do not expose or require a particular resolver library,
operating-system API, thread pool size, or cache. A Process that never receives
a Resolver grant must not initialize name-service machinery, and importing
`std:network/resolvers` alone never initializes it.
