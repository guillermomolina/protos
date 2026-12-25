# Protos Modules v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-11-06

This document is the primary normative owner of module contexts, module identity, loading, caching, initialization, cycles, and module lifetime.

The material below is migrated without intended semantic change from `../PROTOS_LANGUAGE_SPEC.md`. Legacy section titles and numbering are retained so existing references remain understandable.

## Module Contexts and Top-Level Bindings

The language has no special semantic category of global variables.

D242 distinguishes exactly two source-backed import target kinds, **MODULE** and **SOURCE**, both reached through the one ordinary `import` facility. Every source executes inside an ordinary execution-context object; the kinds differ only in which object is the import result.

- A **SOURCE** executes in its own `moduleContext`. Bindings created at its top level are local slots of that `moduleContext`, and importing the SOURCE yields that complete context, including every top-level binding.
- A **MODULE** is a logical module directory containing a mandatory `module.protos` initializer. A directory without that file is not an importable logical module. Its initializer executes in a separate **private initializer context**; bindings created at its top level with bare `:` are local slots of that private context and remain private. Importing the MODULE yields its distinct **public module object**, an ordinary object that delegates to `Object` and carries no export metadata.

```js
// SOURCE geometry.protos
version: "0.1"

printVersion: (output) => {
    output(version)
}
```

Conceptually:

```text
moduleContext (SOURCE import result)
├── version
└── printVersion
```

Inside a MODULE initializer, `context` identifies the private initializer context and `this` identifies the public module object. A MODULE publishes a member by ordinary slot creation on its receiver:

```js
// range/module.protos
implementation: import("./Range.protos")      // private initializer binding
this.Range: implementation.slotValue("Range")  // ordinary public own slot
```

`this.Name: value` creates an ordinary own slot of the public module object immediately, exactly as slot creation on any other receiver does (`OBJECT_MODEL.md`). There is no `export` syntax, export table, Module class, proxy namespace, live binding, temporal dead zone, hoisting, automatic namespace import, or completion-time copying of private bindings. The public visibility of a MODULE is exactly the current set of own slots of its public object; the private bindings of its initializer are never part of it. The initializer's final expression value does not replace the public module object.

Lexical lookup in a MODULE initializer proceeds from the private initializer context, then to the public module object, then to the frozen standard prelude (`EXECUTION_AND_CONTROL.md`). Closures created during module execution capture these contexts through the ordinary lexical-context mechanism; an exported Closure therefore retains access to private initializer bindings it captured. No separate global lookup or global assignment rule exists.

Like every execution context, a `moduleContext` and a MODULE private initializer context delegate through the standard `Context` prototype to `Object` (see Execution Context).

Each module has its own contexts. Modules do not implicitly share mutable global state.

Cross-module visibility is established explicitly: a program obtains a MODULE's public object or a SOURCE's complete context through `import(specifier)` and accesses its slots through ordinary member lookup. Reading a member does not invoke it: when `Range` is an object stored in a slot, `module.Range(...)` is an ordinary send of the message `Range` to `module` and is not automatically a constructor call; a program that wants to construct selects the object first (`Range: module.Range`, then `Range(1, 10)`). Core v0.1 introduces no dedicated import declaration syntax and no export declaration syntax. Module instance identity, caching, initialization, cycle, and failure semantics are defined in the section Module Loading, Identity, and Cycles; host-specific module-specifier resolution is bounded by the resolution rules below.

Universal language facilities such as core prototypes and standard behavior may be supplied through a shared prelude or root lexical environment. Such facilities remain part of the ordinary context and lookup model rather than introducing a global-variable namespace.

The standard prelude is shared but **frozen**. Its slots may be read through ordinary lexical lookup, but unqualified `=` must never mutate a prelude slot. Attempting to modify a binding that resolves only to the frozen prelude signals an assignment error. A module that wants to shadow a prelude binding creates a new local slot with `:`.

```js
Object             // reads the prelude binding
Object = myObject   // ERROR: the prelude binding is frozen
Object: myObject    // OK: creates a module-local binding that shadows it
```

The standard prelude also includes the ordinary binding `fail`. Its callable
Error-signaling behavior is owned by `ERRORS.md`; this document owns only the
binding and lookup consequences. `fail` follows the same frozen-prelude and
ordinary-shadowing rules as other prelude names:

```js
fail              // reads the standard prelude callable
fail = myFail      // ERROR: the prelude binding is frozen
fail: myFail       // OK: creates a module-local binding that shadows it
```

The `fail` spelling is not privileged by the module system. A nearer lexical
binding created with `:` shadows the standard binding normally.

Freezing is shallow, so freezing the prelude is not by itself sufficient to make arbitrary objects referenced by its slots safe to share between Actors. The governing invariant is therefore:

> Any Protos object physically shared between Actors through the standard prelude must be semantically immutable for the duration of that sharing. Mutable Protos state reachable through standard facilities must be Actor-local.

For a physically shared standard object whose ordinary structural state is observable through the open/closed/frozen object model, semantic immutability requires that **the shared object itself be `FROZEN` before guest observation and remain frozen for the sharing interval**. Freezing the prelude is shallow and therefore does not recursively make its slot values safe to share: each physically shared referenced standard object must independently satisfy this rule. In particular, a standard Closure physically shared as prelude/Core behavior has frozen Protos-visible structural state even though invoking or extracting it continues to follow ordinary Closure semantics.

The implementation may physically share immutable implementation artifacts — parsed syntax, bytecode, machine code, immutable metadata, and immutable constant data — where the sharing is semantically unobservable. It may also maintain hidden implementation-only caches or executable metadata when those structures do not constitute Protos-visible mutable state, do not carry Actor-local semantic state across isolation boundaries, and preserve the applicable implementation concurrency contract. Mutable standard-library or runtime **semantic** state belongs to the Actor that uses it. This rule does not change the existing shallow-freeze semantics, does not introduce deep freeze, does not weaken Actor isolation, and does not require implementations to duplicate immutable data unnecessarily.

This preserves module isolation: modules may share immutable standard facilities, but they do not acquire shared mutable global state through the prelude.

Therefore, at top level:

```js
x: value
```

creates `x` as a local slot of the current SOURCE `moduleContext`, or of the current MODULE private initializer context; and, in a MODULE initializer,

```js
this.x: value
```

creates `x` as an own slot of the public module object.

Runtime-provisioned facilities that a host or the Standard Library installs before an initializer executes are installed into the MODULE's private initializer context (or into a SOURCE's `moduleContext`). They never become public members of a MODULE unless its initializer publishes them with ordinary slot creation.
## Standard Library FFI MODULE (LIB028)

`std:ffi` is a source-backed Standard Library MODULE with a public object and
separate private initializer context under D242. Its public declarations and
private Actor-local adaptation metadata follow `FFI.md`. Importing `std:ffi`
loads no native library and creates no FFM session or native authority.
Every Actor that imports `std:ffi` obtains its own ordinary Actor-local MODULE
instance, whose declarations and associations need no native authority.
Its native-memory operations acquire the RootActor's existing provider session
lazily, on first use, through a private initializer facility that is not part
of the MODULE's public object; they load no library and create no importable
MODULE (`FFI.md`, Native memory).
An `ffi:` acquisition of the production native FFM provider is different: it
is admitted only in the Process's RootActor, and in any other Actor it fails
with an ordinary Error before a provider session is opened (`FFI.md`,
RootActor-only native authority). An admitted, independently host-authorized
`ffi:` acquisition otherwise follows the existing foreign-module facade,
Actor-local lifecycle and canonical `ModuleKey` rules, and the canonical key
path reaches the same admission. The generic foreign MODULE rules for every
other provider are unchanged.

## Module Loading, Identity, and Cycles

The importable unit is the **module instance**, the Actor-local ordinary object that `import` returns:

- for a SOURCE, the module instance is the source's own `moduleContext`; the source body executes with it as its current execution context, a top-level binding created with `:` becomes its local slot, and reading a member observes the source's top-level binding slots exactly as they exist at that moment;
- for a MODULE, the module instance is its public module object; the initializer executes in its distinct private initializer context with the public module object as receiver, and reading a member observes the public object's own slots exactly as they exist at that moment.

There is no separate namespace object, wrapper, copy, or proxy. Module identity is ordinary object identity (`===`). A MODULE's public object and a SOURCE's context are never the same object, so `import("./x.protos") !== import("self:x")` even when the MODULE's initializer publishes values drawn from that SOURCE; the published values themselves retain their exact identities.

### Foreign module instances

When a successful resolution yields a canonical `ModuleKey` whose module is provided by a foreign provider rather than by Protos source, the module instance is an **Actor-local Protos module facade over the provider-acquired foreign target**. That facade is the module instance for every rule in this document: it participates in the same canonical `ModuleKey` identity, Actor-local module cache, cache-before-initialization, `INITIALIZING` / `READY` states, cycles and partial initialization, failed-initialization eviction, and retry rules as a source-backed module instance. Within one Actor the same canonical `ModuleKey` yields the same active facade under `===`; distinct Actors obtain distinct facades for the same `ModuleKey`.

The facade is inserted into the Actor-local cache in state `INITIALIZING` before the provider acquisition/initialization of the foreign target that it depends on; a recursive import observing that state returns the same facade. A failure of that initialization follows Failed Initialization below. A foreign module object, host class, foreign module/class value, host wrapper, provider cache, or source-language module cache never replaces the Protos module instance identity. The facade's Protos-facing behavior and any failures it produces follow `VALUES_AND_COLLECTIONS.md` (Foreign Values). This section does not change the module instance of a MODULE or SOURCE.

### `import(specifier)` argument and host-resolution boundary

`import` is supplied as a standard prelude facility and is invoked through the
ordinary call rules. The `specifier` expression is therefore evaluated exactly
once, in ordinary left-to-right argument-evaluation order, before `import`
validates or resolves its value. Effects completed while evaluating the
specifier are not rolled back if validation or later resolution fails.

Core v0.1 accepts a module specifier that is **a semantic `String` value or a genuine resolved module reference**.
Semantic String-family membership is the value-family membership defined by the
Core value model; delegation to a String value or to the standard `String`
prototype does not make an ordinary child object a semantic String. No other
object is accepted merely because it defines String-like messages.

`import` performs no implicit conversion, coercion, formatting, `toString`
dispatch, parsing, invocation, or other user behavior to obtain a specifier.
Consequently `null`, either Boolean, every Number value, Arrays, ordinary
objects other than genuine resolved references, and ordinary objects that merely delegate to String-family objects are
invalid specifiers. An invalid specifier signals an `Error` before the host
module resolver is invoked. Unless another normative specification names a more
specific standard Error prototype, the portable error category is exactly the
Core `Error` guarantee defined by `ERRORS.md`.

A semantic String is passed to the module-resolution boundary with its exact
String value. Core assigns no intrinsic path, URL, URI, package-name, or
filesystem meaning to that text. In particular, Core does not reject the empty
String and does not normalize, canonicalize, case-fold, absolutize, append an
extension to, or otherwise rewrite the String before resolution. Whether any
particular String — including `""`, `"foo"`, `"./foo"`, a path-like spelling, or
a URI-like spelling — can be resolved is host/module-resolver policy.

The host/module resolver may interpret the exact String using the importing
module and its host resolution environment. Host-dependent policy may include,
without limitation, filesystem or package lookup, base locations, implicit
extensions, path separators, case sensitivity, URI schemes, network access,
registries, sandboxing, permissions, and the process by which a successful
resolution is canonicalized. None of those policies becomes a Core language
institution merely because a host chooses it.

A successful resolution must produce the canonical `ModuleKey` required by
Canonical Module Identity below. From that point onward, module identity,
Actor-local caching, cache-before-execute, initialization, cycles, repeated
imports, and failed-initialization retry behavior are Core semantics and are not
host-selectable. The cache is keyed by the resolved canonical `ModuleKey`, not
by the original String spelling. Therefore distinct String specifiers may
resolve to the same `ModuleKey`; within one Actor they then yield the same
module instance under `===` and do not independently execute the module body.

If the resolver cannot resolve an otherwise valid String specifier, or rejects
resolution because of host policy or authority, `import` signals an `Error` and
does not create or cache a module instance for that failed resolution. Core does
not require portable code to distinguish not-found, unsupported-scheme,
permission, sandbox, network, package, or other host-resolution failures by
standard Error prototype unless a normative host/domain specification
independently defines such a taxonomy. Host exceptions, status codes, or
sentinel values must not leak as an alternative to the language-level Error
contract.

Specifier validation and resolution introduce no implicit suspension point in
Core v0.1. A host may perform whatever internal work its resolver requires, but
it must not make an ordinary `import` call observably suspend/re-enter the Actor
unless another normative facility explicitly supplies such a suspension
operation.

### Explicit resolved module references

`import.resolve(specifier)` accepts exactly a semantic String and resolves it
in the acquiring application's existing lexical module-resolution environment,
using the same spelling, authority and canonicalization rules as String import.
It returns a genuine resolved module reference for a source-backed MODULE or
SOURCE target. FOREIGN acquisition is rejected with `Error`; String-based
FOREIGN imports remain unchanged. Invalid arguments and resolution failures
follow the existing import Error contract.

Resolution does not load or execute source, initialize a module, insert an
Actor-local cache entry, or create a pending initialization. Successful
resolution neither proves source existence nor pins mutable workspace bytes.

A reference is an authenticated, immutable, slotless ordinary object delegating
to `Object`, with private canonical target identity. `ModuleRef` names this
semantic concept, not a Prelude prototype, public class or constructor.
`import.isReference(value)` returns a Boolean by exact authentication, without
resolution, initialization, guest lookup or invocation. An ordinary object,
including one delegating to a genuine reference, is not a reference.

Contextual String spelling, canonical target identity, reference-object identity
and Actor-local module instance are distinct. Separate acquisitions may produce
different reference objects for one target. References retain ordinary object
identity, equality and hashing; no new value family is introduced.

`import(reference)` validates the exact resolution-environment association and
applicable Process scope, then loads the retained canonical target without
resolving the original spelling. It uses the same authority checks before cache
observation and the same Actor-local cache, initialization, cycles, failure
eviction and retry rules as String import. MODULE results expose only their
public own exports; SOURCE results retain complete context visibility.

An explicitly delegated reference grants access to its exact authorized target,
including a private MODULE, without granting package-resolution authority or
access to other private targets. It contains no Closure, module instance,
Context, Activation, Task, pending initialization or mutable module record.
Transfer is admitted only through the same-Process Actor creation contract in
`../concurrency/ACTORS.md` §8, within the exact authorized resolution
environment. Ordinary Actor and GroupRef communication, isolated P and
unrelated cross-context transfer reject references. No cross-Process transport,
serialization format, revocation or additional lifetime contract is defined.

### Actor-Local Module Instances

A module instance belongs to one Actor. Each Actor owns an independent module cache.

An Actor is an isolated domain of mutable Protos state and execution. Core v0.1 assumes the Actor isolation principle:

> No shared mutable Protos memory exists between Actors.

The normative Actor concurrency model is defined in `../concurrency/ACTORS.md`. This section depends only on the isolation and ownership consequences stated here and introduces no Actor syntax.

Importing a module does not provide access to mutable module state belonging to another Actor. Conceptually:

```text
compiled/code representation of module foo
                 |
        +--------+--------+
        |                 |
     Actor A           Actor B
       |                 |
     foo@A             foo@B
       |                 |
 moduleContext A     moduleContext B
```

`foo@A` and `foo@B` are distinct module instances with distinct mutable state. There are no process-global mutable module instances. Because a module's `moduleContext` is Actor-local and is captured by closures through the ordinary lexical-context mechanism, closures created during module initialization do not create cross-Actor shared mutable lexical state; closure capture semantics are unchanged.

The runtime may physically share immutable implementation artifacts between Actors, including parsed syntax, bytecode, machine code, immutable metadata, and immutable constant data where otherwise semantically valid. Such sharing must not expose shared mutable Protos state. The observable `moduleContext` and mutable module state remain Actor-local.

### Canonical Module Identity

Module import distinguishes four concepts:

```text
String specifier
    contextual spelling supplied by the program for resolution

resolved module reference
    authenticated ordinary object retaining an already selected canonical target

ModuleKey
    canonical internal target identity, distinct from reference-object identity

module instance
    Actor-local module object returned by import
```

A String specifier is resolved relative to the importing module and the
host/module-resolution environment. Resolution produces a canonical `ModuleKey`.
An already acquired resolved module reference supplies its retained canonical
target without another resolution. Both loading forms then use the same
Actor-local module-instance lifecycle.

The exact external form of a `ModuleKey` is host-defined, but it must provide stable identity. Examples might include canonicalized file URIs, standard-library identifiers, or package identifiers. Two import requests that the resolver determines refer to the same module must produce the same `ModuleKey`.

`ModuleKey` is an internal loader/runtime concept. It is not required to be exposed as a normal language object.

A canonical `ModuleKey` carries its resolved **target kind** — MODULE, SOURCE, or FOREIGN (Foreign module instances) — as part of its identity. The resolver, not the spelling of a specifier prefix, determines the kind. A MODULE key identifies one logical module directory and its `module.protos` initializer; a SOURCE key identifies one exact authorized `.protos` file within its canonical owner. Keys of different kinds never denote the same cache entry, even when a SOURCE file is physically adjacent to a MODULE initializer.

String resolution of source-backed targets obeys these rules:

- **Module-directory discovery.** A MODULE route resolves to exactly one logical directory containing `module.protos`. No `.protos` suffix is appended to a MODULE name, no neighbouring file is consulted as a fallback, no search path is traversed, and importing a MODULE never initializes a parent directory's MODULE automatically. A parent aggregate exists only when a parent directory has its own explicitly authored `module.protos`.
- **Explicit relative SOURCE imports.** A specifier beginning with `./` or `../` and ending in `.protos` names an exact SOURCE file relative to the physical location of the importing MODULE initializer or SOURCE. Resolution stays within the importing target's authorized owner (its package, Standard Library distribution, tool, or direct-file root); traversal outside that owner is rejected. When the selected path of a direct-file entry ends in a symbolic link, the direct-file root is the directory containing the file that the link finally reaches, and the entry's module identity is that file's identity within that root. Otherwise the root is the directory containing the selected path.
- **No direct SOURCE import of an initializer.** A `module.protos` file is never resolvable as SOURCE, so a MODULE initializer cannot execute a second time under a different identity.
- **Namespace collisions and spelling.** Exact spelling is required. Case-fold-ambiguous, case-variant, reserved, or symlink-escaping paths are rejected rather than resolved to a nearby target.
- **Package authority for String routes.** A package's own authorized MODULEs are reached through `self:<logical-path>`. A dependency's MODULE is reached only through `dep:<alias>/<export>` where `<export>` is declared in that dependency's `[exports]` mapping; each `[exports]` value is a logical module directory, never a `.protos` file name. A `dep:` route never reaches a dependency's SOURCE file or an undeclared module directory.

These String-route restrictions do not prohibit the explicit delegation of an
already authorized resolved reference under Explicit resolved module references
above. That delegation authorizes only its retained target; it expands no
`self:`, `dep:` or relative SOURCE resolution authority and preserves the
existing authority checks before cache access.

The distinction is:

```text
specifier resolution / locating code
        may be host-defined

module identity / Actor-local instance / cache /
initialization / cycles / failure
        defined by Protos semantics
```

Once a canonical `ModuleKey` has been determined, the current Actor's module cache is consulted. Within one Actor:

```js
a: import("foo")
b: import("foo")
```

when both imports resolve to the same canonical `ModuleKey`, they refer to the same Actor-local module instance, so `a === b` holds. The module body is not executed again for the second import. Across Actors, the same canonical `ModuleKey` produces distinct Actor-local module instances with distinct mutable `moduleContext`s:

```text
Actor A: canonical foo -> foo@A
Actor B: canonical foo -> foo@B
```

### Cache Before Execution

When an Actor imports a canonical module that is absent from that Actor's module cache:

1. Create the module instance: for a SOURCE, its `moduleContext`; for a MODULE, its public module object together with a distinct private initializer context; for a foreign module, its facade (see Foreign module instances).
2. Insert that module instance into the Actor-local module cache in state `INITIALIZING`.
3. Execute the body: a SOURCE in its `moduleContext`; a MODULE initializer in its private initializer context with the public module object as receiver; for a foreign module, perform the provider initialization of the foreign target.
4. If initialization completes successfully, transition the module to `READY`.
5. If initialization fails, apply the failure semantics defined below.

The critical invariant is:

> **Cache before execute.**

The module must be discoverable through recursive imports before its body has finished executing. This prevents import recursion from repeatedly creating fresh instances.

Module initialization states conceptually include:

```text
INITIALIZING
READY
```

A module that is absent from the cache is not loaded in that Actor. A transient failure state may exist internally while a failed initialization is being handled, but a failed initialization must not remain in the cache as a successfully importable module. These states are semantic concepts and are not exposed through a public state-inspection or reflection API.

The same cache-before-execute invariant applies to an Actor's initial module when, at the start of that module's execution, it has an importable canonical identity. Before its body executes, the runtime resolves that canonical `ModuleKey` and inserts the module instance into the Actor-local module cache in state `INITIALIZING`; an importable initial module is not a mutable module instance that exists outside the cache. See The Initial Module of an Actor.

The Actor-local module cache is authoritative for the currently active module instance. Within one Actor, the cache maps canonical identity to the current active module record:

```text
ModuleKey -> ModuleRecord
```

with at most one record for a given `ModuleKey` at a time. A cache entry whose state is `INITIALIZING` or `READY` represents the active module instance for that key. Removing the entry after a failed initialization ends that instance's status as the active cached module instance. Object reachability and cache membership are distinct concepts: an object is not revoked or invalidated by the removal of its cache entry, and cache membership does not limit whether an otherwise reachable object can remain observable.

### Cyclic Imports

Cyclic module dependencies are valid. For example:

```text
A imports B
B imports A
```

must not recurse indefinitely creating new module instances. When B imports A while A is already `INITIALIZING`, B obtains the same Actor-local A module instance already present in the cache. Conceptually:

```text
import A
   |
   v
cache A as INITIALIZING
   |
   v
execute A
   |
   +--> import B
           |
           v
       cache B as INITIALIZING
           |
           v
       execute B
           |
           +--> import A
                   |
                   v
              return existing
              INITIALIZING A
```

A cycle is not rejected merely because it is cyclic.

### Partially Initialized Modules Are Observable

An import of a module already in state `INITIALIZING` returns that same module instance immediately; it does not wait for the module to become `READY`. The observable state is exactly the state of that module instance at that point in sequential execution: a SOURCE's `moduleContext` with the top-level bindings created so far, or a MODULE's public object with the `this.Name:` slots published so far. A recursive import of a MODULE observes the identical partially initialized public object, never its private initializer context.

For example, suppose module `a` executes:

```js
x: 10
b: import("./b")
y: 20
```

(for a MODULE `a`, the same applies with `this.x: 10` and `this.y: 20`) and module `b` executes:

```js
a: import("./a")
```

When `b` obtains `a` during the cycle:

- `a.x` exists and is readable, because `x: 10` has already executed.
- `a.y` does not yet exist, because `y: 20` has not executed.

Reading a slot that has not yet been created follows the ordinary Protos missing-slot / lookup error semantics. There is no module-specific temporal-dead-zone mechanism, no predeclaration of module slots, and no hoisting of future slot creations merely because the source text contains them later. Normal Protos slot semantics remain authoritative, and there is no special "uninitialized module binding" value.

> **A partially initialized module is the real module instance in its current state, not a placeholder copy.**

### Recursive Import Does Not Suspend

When a recursive import discovers an existing `INITIALIZING` module in the current Actor's cache, the import returns that module instance immediately. It must not suspend waiting for initialization to finish, because suspending would deadlock ordinary cyclic imports within the same Actor. No hidden Actor reentrancy or hidden suspension point is introduced for this case. Actor reentrancy remains identifiable only from explicit suspension operations.

### Explicit Suspension During Initialization

A module initializer may contain explicit suspension points. In particular, the
initial module of an Actor initialization, and every import it executes, may
suspend in `value()` on a pending Future (D251-A1,
`../concurrency/FUTURES_AND_TASKS.md` §29, Actor initialization suspension).
Such a suspension pauses the one initialization attempt in progress; it is not
a new attempt and not a failure. The following invariants hold:

- the module instance is cached before its initializer executes, exactly as in
  Cache Before Execution;
- during the suspension the same `ModuleKey`, the same `ModuleRecord`, and the
  same public MODULE object or SOURCE `moduleContext` remain the active cached
  instance in state `INITIALIZING`;
- the bindings of a MODULE's private initializer context remain private;
- a recursive import that finds the `INITIALIZING` record returns the partially
  initialized instance immediately and does not wait for its completion (see
  Recursive Import Does Not Suspend); `import()` never waits for `READY`;
- resuming a suspended initializer continues the same attempt; it never starts
  a second initialization attempt and never re-executes the part of the body
  that completed before the suspension point;
- the module transitions to `READY` once, when its body actually completes;
- when the Actor terminates, a suspended initializer never resumes and its
  attempt fails; an initializer segment already executing when termination
  begins is not interrupted; if that segment next suspends, the attempt fails
  without resuming, and in every case the Actor initialization can no longer
  publish `READY` (`../concurrency/FUTURES_AND_TASKS.md` §29, rule 9);
- a failed initialization removes the cache entry under Failed Initialization,
  without undoing effects already performed and without invalidating ordinary
  references to a partial instance that escaped.

The module state `READY` is distinct from the `READY` lifecycle state of the
owning Actor (`../concurrency/ACTORS.md` §9). The initial module of an Actor
initialization becomes `READY` when its body completes, before the bootstrap
binding is selected; the Actor becomes `READY` only after the binding produced
its behavior object. Termination of the Actor while its initialization is
suspended ends that Actor's module state with it (Actor Lifetime and Module
Lifetime); no suspended initializer resumes afterwards.

### Successful Initialization

When execution of the module body completes normally, the cached module instance transitions:

```text
INITIALIZING -> READY
```

The same module instance — the same SOURCE `moduleContext`, the same MODULE public object, or for a foreign module the same facade — remains cached; a MODULE initializer's final expression value never replaces it. Subsequent imports in that Actor return that instance without re-executing the module body. No new module identity is created merely because initialization completed.

### Failed Initialization

If module initialization terminates with an unhandled error:

- the initiating `import()` fails with that error according to the normal error-propagation model;
- the failed module instance does not remain as a successfully cached module;
- the module's cache entry is removed for that failed initialization attempt;
- a later import may attempt initialization again and may create a fresh module instance.

A failed initialization attempt does not permanently poison the Actor's module cache. A failed partial module instance is not defined as reusable by a later independent import. If cyclic participants obtained a reference to the partially initialized instance before failure, no rollback of already-executed observable effects or object references is invented. Protos errors do not reverse effects that already occurred unless an existing rule explicitly says otherwise.

> Removing the failed module from the module cache does not time-travel or undo side effects already performed during its failed initialization.

A later import after cache removal creates a new initialization attempt and therefore a new module instance:

```text
import foo
    create foo#1
    cache foo#1 as INITIALIZING
    execute
    unhandled error
    remove foo#1 from cache
    import fails

later:

import foo
    create foo#2
    cache foo#2 as INITIALIZING
    ...
```

If a reference to a failed partial instance escaped during initialization, that object remains an ordinary, reachable Protos object after its cache entry is removed. It is the same object it was before failure: it is not revoked, not rolled back, and does not enter a hidden invalid-object state. It is only no longer the Actor's active cached instance for that canonical `ModuleKey`, and its continued existence does not prevent a later import from creating a fresh instance.

The failed instance and a later successful instance may therefore both remain reachable in the same Actor:

```text
foo#1
    state INITIALIZING
    a reference escapes during partial initialization
    initialization fails
    cache entry removed

later:

foo#2
    created by a new import
    becomes READY
```

with:

```text
foo#1 !== foo#2
```

Only `foo#2` is the current active cached module instance for that `ModuleKey`. This coexistence does not violate Actor isolation, because both objects belong to the same Actor. No tombstone, revocation, identity mutation, or hidden invalid-object state is introduced for a failed instance.

### Actor Lifetime and Module Lifetime

An Actor's module cache and its Actor-local module instances belong to that Actor's isolated runtime state. When the Actor dies, its module instances die with it unless some implementation artifact is independently retained for non-observable purposes. Another Actor does not inherit or take ownership of those mutable module instances. Creating a new Actor does not inherit the creator's module cache or live module contexts.

### The Initial Module of an Actor

The initial module executed by an Actor follows the same conceptual module-context model: it executes in contexts that belong to that Actor (a SOURCE `moduleContext`, or a MODULE private initializer context with its public module object), and its module state is Actor-local rather than process-global. A new Actor does not inherit its creator's initial module context.

The Actor's initial module is executed directly by the Actor that owns it rather than obtained through `import()`. That direct execution does not place the initial module outside the module model when the initial module has an importable canonical identity.

Whether the Actor's initial entry is treated as an importable initial module or as a standalone non-importable entry point is determined when execution of that entry begins; the choice is not revisited while the instance exists. The importable path below always starts a module through the ordinary cached lifecycle and never adopts or re-registers an instance that was already executed as a standalone entry point. Standalone execution is described in Initial Modules Without an Importable Canonical Identity.

If the initial module can be resolved by `import()` to a canonical `ModuleKey`, then before executing its body the runtime:

1. determines or assigns that canonical `ModuleKey`;
2. creates the module instance (a SOURCE `moduleContext`, or a MODULE public object together with a distinct private initializer context, never reusing that private context as the public object);
3. inserts that instance into the Actor-local module cache in state `INITIALIZING`;
4. executes the body exactly as for an imported module of the same kind;
5. transitions the instance to `READY` on successful initialization;
6. on failed initialization, removes that cache entry according to the failure semantics defined above.

The same cache-before-execute invariant that applies to imported modules therefore applies to an importable initial module, preventing creation of a second instance when another module imports the Actor's initial module during its initialization. For example:

```text
main imports b
b imports main
```

behaves conceptually as:

```text
Actor startup:

canonical main -> ModuleKey(main)

create main#1
cache ModuleKey(main) -> main#1 / INITIALIZING

execute main#1
    |
    +--> import b
            |
            v
        create b#1
        cache ModuleKey(b) -> b#1 / INITIALIZING
            |
            +--> import main
                    |
                    v
              return existing main#1
```

The recursive import must not create `main#2`.

If the Actor's initial module was registered in the cache because it has an importable canonical `ModuleKey`, and its initialization fails, the same failure rule applies as to any other failed module initialization: the cache entry is removed, no successful-looking cache entry is preserved, effects already performed are not rolled back, and the runtime does not invent an automatic retry as part of Actor startup. Whether failure of the Actor's initial module terminates that Actor or its Process remains governed by the existing Actor and root failure semantics, which this section does not redefine.

#### RootActor message-service bootstrap entry

When the host explicitly selects the optional RootActor message-service bootstrap
entry (`../concurrency/ACTORS.md` §32), the RootActor's initial module is always
an importable initial module of the lifecycle above:

1. its canonical `ModuleKey` is fixed by the host before execution begins and is
   not re-resolved afterwards;
2. exactly one module instance is created for it in the RootActor;
3. that instance is inserted into the RootActor's module cache in state
   `INITIALIZING` before its body executes;
4. the RootActor's bootstrap-local slots are installed before the first source
   expression (RootActor Process bootstrap slot below): on a SOURCE's
   `moduleContext`, or on a MODULE's private initializer context — never on its
   public module object;
5. only after the module initializes successfully is the bootstrap binding
   selected, as an exact own slot of that module instance (the SOURCE's complete
   context or the MODULE's public object), with no delegated lookup, no inherited
   fallback, and no search of MODULE private initializer bindings; and
6. the binding is invoked in the same RootActor, with that module instance's
   environment, and the module body is not executed a second time to obtain the
   behavior.

The initial module and the binding invocation may suspend in pending `value()`
calls under Explicit Suspension During Initialization; the bootstrap-local slots
are installed once, before the first source expression, and a resumption never
provisions them again.

Cyclic imports of the initial module return that same cached instance, and failed
initialization follows the failed-initialization rule above; failure is RootActor
initialization failure under the Actor specification. This mode adds no export
system, alternative module namespace, or global service binding, and it does not
change the semantics of host evaluations in the default direct-entry mode
(Host-initiated evaluations in an embedded RootActor).

### RootActor Process bootstrap slot

`../io/PROCESS_IO.md` owns the capability/authority contract for the RootActor's
local `process` slot. This module specification owns lifecycle placement only: the
host creates that slot after the initial context exists (and, for an
importable initial module, after cache-before-execute registration) but before the
first source expression executes. For a MODULE it is a slot of the private
initializer context and is therefore private initialization authority: it never
becomes a public member unless the initializer publishes it with ordinary slot
creation. It is ordinary local state thereafter. Imported modules and non-root
Actor initial modules do not receive it implicitly.

The same lifecycle placement applies to every other optional bootstrap-local
grant of the RootActor initial module, including the D253-C1 `clock` slot
(`../io/CLOCK.md`), the D269-F2 `timing` slot (`../io/TIMING.md`), the D229-B1 `execution` slot
(`../io/EXTERNAL_PROCESS.md`), the D310-G `hostPaths` slot
(`../io/FILESYSTEM.md` §20.6) and the D223-A1 `resolver` slot
(`../io/PROCESS_IO.md`, Root resolver capability provisioning). The
`std:network/resolvers` module (`../io/NETWORK.md` §14.1) and its grant are
separate: importing that module yields only the authority-free `Resolver`
protocol prototype and the `ResolutionError` prototype, installs no `resolver`
slot, creates no Resolver capability, and initializes no name-service
machinery. Neither member is a standard-prelude binding.

Importing or loading SOURCE or MODULE code, including code from the
distribution, a package or an embedding catalog, never grants external OS
execution. No module exports the `execution` slot implicitly.

### Initial Modules Without an Importable Canonical Identity

Core v0.1 does not require the host to assign a fabricated filesystem or package identity to every possible host entry point. If, when execution of an Actor's initial entry begins, that entry is not importable through the host's module resolver and therefore has no canonical `ModuleKey` reachable by `import()`, it executes as a standalone entry point and remains outside the normal import lookup namespace. The instance created for that standalone execution:

- is a SOURCE in kind and is Actor-local: it executes in a `moduleContext` belonging to the Actor that launched it, and that mutable `moduleContext` is not shared with another Actor;
- has no canonical `ModuleKey` and is not registered in the Actor-local module cache, so no `import()` can address it and it never aliases an imported module;
- is never retroactively assigned a canonical identity or adopted into the module cache, even if the host's resolution capabilities change after that execution began.

No fake registration under an invented import identity is required for such an entry point. Whether the Actor's initial entry is importable or standalone is determined when execution of that entry begins and is not recomputed later.

If the host later makes code equivalent to that standalone entry importable under a canonical `ModuleKey`, that does not change the identity or status of the standalone instance already created; the host may add resolution capability, but the standalone instance does not thereby acquire a `ModuleKey`. A subsequent `import()` that resolves to that canonical `ModuleKey` follows the ordinary Actor-local module-cache rules of the previous subsections: on a cache miss the runtime creates a new module instance, caches it as `INITIALIZING`, and executes its body through the lifecycle described in The Initial Module of an Actor. The standalone instance and that later cached instance are therefore distinct objects under `===`, and the module body and its side effects may execute again. This is not a double initialization of a single module instance, because the standalone instance never was the cached module instance for that `ModuleKey`. No retroactive cache registration, module-instance adoption, identity mutation, cache migration, source-code deduplication, or rollback of the standalone execution is introduced.

### Persistent CLI REPL evaluations

The persistent CLI REPL (`../concurrency/FUTURES_AND_TASKS.md` §29, Persistent
CLI REPL execution and suspension) evaluates every submitted unit in its single
existing persistent non-importable lexical context. Lexical bindings, Closure
identity, object identity and Actor-local module-cache identity persist across
submitted units, including across suspension. A submitted unit is not an
ordinary module import, has no `ModuleKey` and does not create a synthetic
module instance. This subsection does not change the standard Polyglot
`Context.eval` namespace rules of the next subsection.

### Host-initiated evaluations in an embedded RootActor

This subsection applies when a host embeds Protos through a standard Polyglot
Context and submits sources for evaluation. `../io/PROCESS_IO.md` owns Process
bootstrap and authority for that embedding; this subsection owns module
placement only.

The first valid host evaluation in a Context is the initialization of the
RootActor's initial module, following The Initial Module of an Actor and
Initial Modules Without an Importable Canonical Identity. Each later host
evaluation submitted while that Process is live is an additional direct entry
executed by the same RootActor. Execution, suspension and work left pending by
all these evaluations, including the first, are owned by
`../concurrency/FUTURES_AND_TASKS.md` §29, "Suspendible host-initiated RootActor
entries". A later evaluation is not a new Actor, an implicit `import()`,
or a REPL step: no REPL namespace, accumulated top-level scope, or implicit
binding carry-over between entries exists.

Source identity, Source name, or Source content does not create a `ModuleKey`.
Only the host's module resolver and an importable canonical identity determine
whether an entry has a `ModuleKey` and therefore participates in the Actor-local
module cache.

- When an entry resolves to a canonical `ModuleKey` whose cached instance is
  `READY`, the entry reuses that instance without re-executing its body and
  produces the terminal result stored by that instance's initial successful
  initialization. No module effect is repeated.
- When an entry resolves to a canonical `ModuleKey` with no cached instance, it
  follows the ordinary importable lifecycle of The Initial Module of an Actor.
- When an entry has no `ModuleKey`, each evaluation creates a distinct
  standalone `moduleContext`, even when the same Source is evaluated again. No
  `ModuleKey` is invented for such an entry, and historical module identities
  are never modified, adopted, or reassigned.

Cache-before-execute, `INITIALIZING`, cyclic imports, observable partially
initialized modules, removal of the cache entry after failed initialization,
and absence of rollback apply to these entries exactly as defined above.

The host-visible binding scope is a stable host-facing view selecting the
`moduleContext` of the last host entry that completed normally. The selection
changes only after a normal completion; an entry that fails leaves the previous
selection unchanged. The scope exposes exclusively the own local slots of the
selected `moduleContext`: it does not expose the prelude, delegated slots, an
export registry, or any other module. The scope is read-only from the host;
Protos code may still mutate those ordinary slots under normal semantics.

A host read of a slot whose value is a Closure follows the receiver-bound
extraction semantics owned by `CALLABLES.md`: each such read produces a fresh
extraction. A host value retained from an earlier read keeps exactly that
extraction (its Closure identity, lexical capture, `this`/`methodHome`
binding, argument handling, native behavior, and non-local return semantics);
it never re-reads the slot and is not redirected by a later evaluation or a
later change of the selected `moduleContext`.

After fatal termination of the Process, the scope exposes no live module
members and no host entry re-enters guest execution.

### `import()` and Bindings

Imports are eager by default. Lazy dependencies are expressed explicitly using ordinary language mechanisms such as closures rather than by implicit lazy-import semantics.

The module specifier is an ordinary expression. The language does not require import syntax to introduce names into the current lexical scope; an import operation simply yields the module instance, which the program can bind explicitly:

```js
math: import("math")
math.sin(x)
```

No ES-module-style static binding declarations, CommonJS `exports`, Python namespaces, or another language's module syntax are introduced. Core v0.1 defines no export declaration syntax and no separate export mechanism: a MODULE's directly observable surface is the own slots of its public object, created by ordinary `this.Name:` slot creation, and a SOURCE's directly observable surface is its complete top-level binding slots. Cross-module visibility remains explicit.

```js
range: import("self:range")   // MODULE: the public object
Range: range.Range            // select the published object
item: Range(1, 10)            // ordinary call of the selected object

source: import("./range/Range.protos")  // SOURCE: the complete context
source.privateHelper                    // every top-level binding is visible
```

Beyond the D242 resolution rules of Canonical Module Identity, the exact resolver rules for files, packages, standard-library locations, and other host-specific sources remain host policy.

# Actor/module isolation integration migrated from the legacy concurrency ledger

## 34. Actor Module State

**CLOSED --- REVISED**

Each Actor owns its module state: an Actor-local module cache and the
module contexts (module instances) belonging to that Actor.

Actors do not inherit mutable module contexts from their creator.

If two Actors import the same module, mutable module-level state is
logically separate in each Actor.

The runtime may physically share immutable implementation artifacts such
as compiled code, immutable metadata, frozen core objects, or shared
prelude implementation, provided that the sharing is not observable as
shared mutable Protos state.

Per canonical module identity, an Actor has at most one active cached
module instance at a time; the Actor-local module cache is authoritative
for the currently active module instance. Cache membership and ordinary
object reachability are distinct. This is not a lifetime-wide "module
singleton" guarantee: an Actor is not limited to a single historical
object per canonical module identity. A module instance whose
initialization failed and whose cache entry was removed may remain
reachable through ordinary escaped references while a later fresh
instance is the Actor's active cached module instance for the same
canonical identity. Both objects belong to the same Actor, so their
coexistence does not violate Actor isolation.

The full module lifecycle rules (a source-backed module instance equals its
`moduleContext`, a foreign module instance is its Actor-local facade,
Actor-local cache-before-execute, cache states,
cyclic-import and failure handling, and the initial module of an Actor)
are defined in the canonical module-lifecycle sections of
`MODULES.md` and the non-normative runtime integration model. This
section states only the Actor isolation and ownership consequences that
the concurrency model depends on.
## 34A. Module Implementation Sharing Is Semantically Invisible

**CLOSED**

Core v0.1 fully separates **module semantic state** from **module implementation
artifacts**.

For a given canonical module identity, each Actor's active module instance,
`moduleContext`, mutable slots, initialization state, and module-cache membership
remain Actor-local exactly as defined by this document's module lifecycle.
No process-global mutable module instance exists.

An implementation may physically share artifacts that do not constitute mutable
Protos module state, including:

- parsed syntax or immutable syntax trees;
- bytecode or other executable intermediate representation;
- machine code/JIT code;
- immutable metadata;
- immutable constant data whose sharing is already semantically permitted;
- read-only loader/compiler/runtime bookkeeping whose identity is not exposed as
  a Protos value.

Such sharing is an implementation optimization only. Programs must not be able
to distinguish, through portable Core observations, whether two Actors execute
one physically shared code object or two physically duplicated ones.

In particular, implementation-artifact sharing must not cause Actors importing
the same canonical module to share:

- mutable module slots;
- lexical execution contexts;
- closure captures;
- mutable object identity created by module initialization;
- initialization progress/failure state;
- module-cache entries;
- dynamic handlers, return homes, Futures/tasks, resources, or Actor-local
  authority.

Likewise, compiling, caching, deduplicating, interning, unloading, recompiling,
or JIT-specializing implementation artifacts must not change the normative
module-instance identity or lifecycle observed by Protos code.

An implementation may choose per-Process, per-Node, or otherwise broader
physical caches for immutable artifacts, or choose no sharing at all. Cache
placement, eviction, code deduplication, compilation tiers, and artifact identity
are not Core semantic surfaces.

If a future facility exposes code identity, hot-update/version selection,
reflection over compiled artifacts, or implementation-level module handles, that
facility must define its own observable contract. It must not retroactively make
ordinary module implementation sharing visible.

This closes the former open ledger item `Module implementation sharing`; the
remaining module semantics are already fixed by this document's normative
module-lifecycle rules.

## 72. Standard Prelude Sharing

**CLOSED**

The standard prelude is shared between Actors and isolated P domains and is
frozen. Freezing is shallow, so freezing the prelude does not by itself make
arbitrary mutable objects referenced by its slots safe to share across isolation
domains.

Rule:

> Any Protos object physically shared across Actor/P isolation boundaries
> through the standard prelude must be semantically immutable for the duration
> of that sharing. Mutable Protos state reachable through standard facilities
> belongs to the isolation domain that uses it unless another normative rule
> explicitly provides a safe capability boundary.

Consequences:

-   The prelude itself may be physically shared, and its slots may refer
    to immutable Protos objects.
-   A prelude slot must not let two Actor/P isolation domains share mutable
    Protos state.
-   Mutable standard-library or runtime state — such as an Actor's module cache
    and module instances, or P-local mutable library state — belongs to the
    isolation domain that uses it.
-   The implementation may physically share immutable implementation
    artifacts such as parsed syntax, bytecode, machine code, immutable
    metadata, and immutable constant data where the sharing is
    semantically unobservable.

The existing rule that freeze is shallow is unchanged: no deep freeze is
introduced. Actor isolation is not weakened, and implementations are not
required to duplicate immutable data unnecessarily.

## 73. Standard Runtime Metadata (`std:runtime`)

*D205 / LIB022-A.* This section defines one Standard Library module. It does
not change `import()`, canonical module identity, Actor-local module instances,
cache-before-execute, failed-initialization eviction, or the Standard Prelude
Sharing rule above.

```text
Module:            std:runtime
Public operations: info/0
Result:            fresh frozen ordinary Object
Delegation parent: Object
Own slots:         exactly four
Slot values:       String
Failures:          fresh ordinary Error
```

The module instance exposes exactly one public slot, `info`. It exposes no
other operation, facility, helper object, or bootstrap slot, and adds no
Prelude binding.

`info()` accepts no arguments. Each successful call answers a newly created
ordinary Object whose parent is `Object`, whose local slots are exactly the four
below, each holding a semantic `String`, and which is frozen before it becomes
observable. Distinct calls answer distinct objects; no snapshot is cached or
shared, and a later call never changes an earlier result.

| Slot | Value |
|---|---|
| `implementation` | Exactly `"Protos"`. |
| `implementationVersion` | The distribution's implementation version: the packaged implementation version when present and nonempty, otherwise the distribution-supplied version when present and nonempty, otherwise `"development"`. It is the same identity reported by the command-line `--version`. Supplied versions are reported verbatim. |
| `engineVersion` | The nonempty version of the host Engine that owns the currently entered Context. Its format is opaque and implementation-defined. |
| `platform` | `"NATIVE_IMAGE"` when the runtime executes as an ahead-of-time compiled native image, otherwise `"JVM"`. It does not describe optimization or JIT state. |

Ownership and availability:

-   Every value is observed when `info()` is invoked, from the Context in which
    the call executes. Importing the module, initializing it, accessing a
    cached module instance, and unrelated execution retrieve no runtime
    metadata.
-   `info()` does not initialize a debugger or otherwise alter the observed
    Context. A snapshot reports no execution, compilation, debugging, or
    instrumentation mode; no such mode is observable.
-   Calling `info` with one or more arguments, or when a required metadata
    source is unavailable, signals a fresh ordinary `Error`. No partially
    populated snapshot escapes, and no value is fabricated.

Authority: importing `std:runtime` or calling `info()` grants no host, foreign,
debugging, or inspection authority. A snapshot contains only Strings; it
exposes no Context, Engine, Actor, Task, Process, executable, or other
implementation object.

Each Actor that imports `std:runtime` receives its own module instance under
the ordinary Actor-local module rules; any private machinery that instance
uses belongs to that Actor-local instance and is not a Prelude-shared object.

## 73A. Standard Runtime Inspection (`std:inspect`)

*D205 / LIB022-B.* This section defines one Standard Library module whose
availability depends on authority granted by the host. It does not change
`import()` for any other module, canonical module identity, Actor-local module
instances, cache-before-execute, failed-initialization eviction, the Standard
Prelude Sharing rule, or §73.

```text
Module:            std:inspect
Public operations: representation/1, callableInfo/1, bytecode/1, truffleTree/1
Result:            non-empty String
Text format:       implementation-specific; unstable across versions
Authority:         Context option protos.Inspect (Boolean, default false)
Failures:          fresh ordinary Error
```

The module instance exposes exactly the four public slots above. It exposes no
other operation, facility, helper object, or bootstrap slot, and adds no
Prelude binding.

Authority:

-   The only authority is the Context option `protos.Inspect`, a Boolean that
    defaults to `false` and is fixed for the life of the Context. It is
    independent of host debugging: a debugger enabled by the host does not
    authorize inspection, and enabling `protos.Inspect` enables no debugger.
-   Importing `std:inspect` in a Context without that authority signals a fresh
    ordinary `Error`. The check is made against the currently entered Context
    before any cached Actor-local instance is consulted, so a module instance
    cached earlier never bypasses it.
-   Every operation re-checks the authority of the currently entered Context;
    retaining a reference to a module operation grants nothing in a Context
    without the authority.
-   Inspection grants no interop, Context, Actor, Process, or Task authority,
    and gives no foreign value, callback, Process, or Actor any additional
    authority.

Operations:

-   Every operation accepts exactly one argument. A successful call answers a
    non-empty `String` whose text is diagnostic and implementation-specific;
    no text format is specified and it may change between versions. Results
    contain only Strings and never expose a physical root, call target, or
    other implementation object.
-   `representation(value)` answers a shallow classification of `value`'s
    representation family. It does not enumerate slots, members, elements,
    String contents, captures, receivers, callbacks, or handles, and invokes
    no guest code. A value that cannot be classified safely signals an
    ordinary `Error`.
-   `callableInfo(closure)` requires a Closure. It describes whether the
    Closure has a native body or a source definition, and for a source-backed
    Closure only facts that exist or that are actually obtained, such as its
    definition's source span and whether its execution plan is prepared. A
    native Closure is supported when it can be classified.
-   `bytecode(closure)` and `truffleTree(closure)` require a source-backed
    Closure with an available source and a legitimate physical projection
    owned by the currently entered Context. They describe, respectively, the
    physical Bytecode instructions and the physical node tree of that
    projection. Neither is the semantic Closure definition, and neither is
    compiler intermediate representation; no operation reports compilation,
    optimization, or JIT state.
-   Preparing or rematerializing an execution plan or a Context-local
    projection is permitted only on demand, during an explicit inspection
    request.
-   No operation calls the inspected Closure.

Failures: wrong arity, a wrong argument type, missing authority, a projection
not owned by the currently entered Context, an unavailable physical
representation, and failed preparation or materialization each signal a fresh
ordinary `Error`. No empty String or other substitute result is answered.

Execution: inspection does not change how the Context executes or how its
code is lowered, and imposes no cost on programs that do not import the
module.

Each Actor that imports `std:inspect` in an authorized Context receives its own
module instance under the ordinary Actor-local module rules; any private
machinery that instance uses belongs to that Actor-local instance and is not a
Prelude-shared object.
