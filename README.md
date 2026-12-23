<p align="center">
  <img src="docs/assets/branding/protos-logo.png" alt="Protos" width="360">
</p>

<p align="center">
  <a href="https://github.com/protoslang/protos/actions/workflows/tests.yml?query=branch%3Amain">
    <img src="https://github.com/protoslang/protos/actions/workflows/tests.yml/badge.svg?branch=main" alt="CI status" title="CI status on main">
  </a>
  <a href="https://www.reddit.com/r/Protos/">
    <img src="https://img.shields.io/badge/Reddit-r%2FProtos-FF4500?logo=reddit&amp;logoColor=white" alt="Reddit: r/Protos" title="Join the Protos community on Reddit">
  </a>
  <a href="https://x.com/ProtosLang">
    <img src="https://img.shields.io/badge/X-%40ProtosLang-000000?logo=x&amp;logoColor=white" alt="X: @ProtosLang" title="Follow Protos on X">
  </a>
</p>

> ### 🚀 Install Protos on Linux
>
> Use the version-independent **Native Image installer** on supported Linux
> x86_64 systems (dynamic glibc 2.39+). It selects a compatible published
> Native prerelease and installs it locally without Java, GraalVM, or Maven.
> The separately published portable JVM artifact remains available for
> compatibility and Java embedding; it is never an installer fallback.
> From the DIST022 / PLAT073-C implementation onward, new JVM artifacts
> use Java 25 classfiles (major 69) and the exact release-pinned GraalVM/JDK
> 25 runtime. Earlier published releases retain their own contracts.
>
> **[Try Protos →](docs/guide/00-try-protos.md)** ·
> **[Published releases →](https://github.com/protoslang/protos/releases)**

# Protos

> **Core language:** v0.1 draft specification\
> **Reference implementation:** active development

Protos is an experimental object-oriented programming language built from a
small set of composable mechanisms: **objects, slots, delegation, messages,
execution contexts, closures, Futures, and Actors**.

There are **no classes**. Objects delegate directly to other objects, and
`Object` is the unique root of the delegation hierarchy. The language is
designed from first principles rather than by adding prototype syntax to a
class-based model.

The name **Protos** reflects this prototype-based model: objects can serve as
prototypes for other objects through delegation without belonging to a separate
prototype value category.

The Core v0.1 specification remains a draft, while a working reference
implementation and command-line interface are under active development. See
[`pom.xml`](pom.xml) for the current implementation version, the
[`Protos Development` Project](https://github.com/orgs/protoslang/projects/1)
and [GitHub Issues](https://github.com/protoslang/protos/issues) for live
project coordination, and
[`docs/project/registries/IMPLEMENTATION_STATUS.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/registries/IMPLEMENTATION_STATUS.md)
for durable implementation/closure history.

## Try Protos

On supported **Linux x86_64 with dynamic glibc**, install the latest eligible
published Native Image with the stable installer URL. No JDK, GraalVM, Maven,
or Protos source checkout is required, and an ordinary user does not need root:

```sh
curl -fsSL https://raw.githubusercontent.com/protoslang/protos/main/dist/install.sh | sh
"$HOME/.local/bin/protos" --version
"$HOME/.local/bin/protos" -e 'print("Hello, Protos!")'
```

The installer verifies the official Native manifest, checksum, and archive,
then atomically activates a versioned Native tree. The installation prefix is
`$HOME/.local` for an ordinary user, `/usr/local` when run as root (effective
UID 0), or any absolute path given with `--prefix PATH`; the command is
`<prefix>/bin/protos`. A root installation does not depend on `/root`, so other
users can run `/usr/local/bin/protos`. The installer never escalates with
`sudo`. Running the same command later checks for a compatible update; the
script URL does not change with the release version. It does not install the
JAR or change your shell profile. If `<prefix>/bin` is missing from `PATH`, the
installer prints a setup hint.

To review the script before executing it, to pin a release, to list, roll
back, or remove installed versions, or to install a locally built Native
SNAPSHOT offline, see the [Try Protos guide](docs/guide/00-try-protos.md).
The same script installs the separate portable JVM distribution only with an
explicit `--portable`; it needs an exact external GraalVM, which the script
never installs. Both archives can also be extracted manually from
[published releases](https://github.com/protoslang/protos/releases).

## Why Protos?

Protos tries to minimize the number of **independent semantic rules** a
programmer must learn, not merely the number of keywords.

-   **One object-and-slot model.** Ordinary object state, module bindings, and
    lexical bindings all use slots rather than unrelated storage concepts.
-   **Creation and modification are different operations.** `:` creates a slot;
    `=` modifies an existing slot. The runtime does not guess which one was
    intended.
-   **Lexical state is explicit in the model.** What programmers commonly call
    local variables are slots of execution-context objects, and closures capture
    those contexts by reference.
-   **Closures are the single executable value.** A method is an invocation role
    of a Closure, not a second callable value kind.
-   **Scale by composition.** Futures, structured tasks, isolated parallel
    execution, and Actors extend the same object/message/Closure universe rather
    than replacing it with an unrelated concurrency model.
-   **Predictable mutation and lookup.** Member reads may delegate; writes never
    silently modify an ancestor prototype.

For the broader rationale behind these choices, see
[`docs/design/PROTOS_DESIGN_PHILOSOPHY.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/history/protos-docs-2026-11-15/docs/design/PROTOS_DESIGN_PHILOSOPHY.md).

## Design goals

-   **Everything is an object.**
-   **Prototype-based delegation only.** No classes or class hierarchy.
-   **Single, immutable delegation parent.**
-   **Member reads may delegate; writes do not delegate.** Lexical bindings use
    a separate execution-context chain.
-   **Uniform execution contexts.** Parameters, temporaries, and
    top-level bindings are slots of context objects.
-   **Closures are the single executable value.** A method is a role a
    closure takes when invoked through an object, not a separate kind of
    value.
-   **Dynamic typing.** Behavior matters; declared static types do not
    exist in the core language.
-   **Messages over special syntax.** Language mechanisms should be
    ordinary object behavior whenever practical.
-   **Minimal historical baggage.** No `class`, `new`, `var`, `let`,
    `const`, `undefined`, `async`, `await`, or automatic semicolon
    insertion.
-   **Predictable semantics.** Evaluation is left-to-right, object
    delegation is explicit, and implementation optimizations must not
    change observable behavior.

## A first look

Objects are created directly from other objects:

``` js
animal: {
    alive: true

    speak: () => {
        print(name)
    }
}

dog: animal {
    name: "Rex"
}

dog.speak()
```

`dog` delegates to `animal`. The inherited `speak` closure executes with
`dog` as `this`, so the bare `name` resolves to `"Rex"`.

There are no classes and no constructors involved in this example.

## Slots

A slot associates a name with an object.

The language deliberately distinguishes **creation** from
**modification**:

``` js
x: 10
x = 20
```

The rule is:

``` text
: creates
= modifies
```

Reads may follow the delegation chain, but writes never do:

``` js
animal: {
    alive: true
}

dog: animal {
    name: "Rex"
}

dog.alive          // true
dog.alive = false  // error: alive is not local to dog
dog.alive: false   // explicit local override
dog.alive = true   // OK
```

This prevents a descendant from accidentally mutating an ancestor
prototype.

## Bindings are slots of execution contexts

Protos has no separate semantic category for a local variable. Parameters,
temporary bindings, and other lexical locals are slots of the current execution
context, and execution contexts are themselves objects.

That does **not** mean lexical state and receiver state are the same thing.
They use the same slot mechanism but participate in different lookup relations:

``` text
bare lexical binding        execution-context chain
object state                receiver + delegation chain
```

For a bare name, creation, modification, and reading are deliberately different
operations:

``` js
x: 10   // create x in the current execution context
x = 20  // modify the nearest existing eligible binding
x       // read through lexical lookup, then receiver lookup when applicable
```

This model is explained step by step in
[`docs/guide/01-bindings-contexts-and-state.md`](docs/guide/01-bindings-contexts-and-state.md).

## Delegation

`Object` is the unique root object.

``` text
Object
  ↑
animal
  ↑
dog
```

`Object` has no delegation parent. Every other object has exactly one
delegation parent, and that parent is fixed when the object is created.

A bare object literal delegates directly to `Object`:

``` js
point: {
    x: 10
    y: 20
}
```

An explicit parent expression creates an object that delegates to that
object:

``` js
dog: animal {
    name: "Rex"
}
```

## Closures and methods

Closures use a single syntax:

``` js
add: (a, b) => {
    a + b
}
```

There is no separate `Method` value in the core language.

A closure stored in a slot acts as a method when invoked through an
object:

``` js
dog.speak()
```

Reading the slot does not execute it:

``` js
f: dog.speak
```

The extracted closure retains the receiver binding, so it can later be
invoked as:

``` js
f()
```

while preserving the receiver associated with the method extraction.

## `this`, `context`, and `super`

`this` is the current receiver:

``` js
this.name
```

`context` is the current execution-context object. Parameters, temporary
bindings, and local slots live in execution contexts.

`super` is deliberately **not a value**. It is special lookup syntax for
continuing a message lookup after the object where the current method
was found while preserving the original receiver:

``` js
super.speak()
```

## Non-local return

The language uses:

``` js
^value
```

for non-local return.

Its semantics follow the home-activation idea used by Smalltalk-family
block closures: a nested closure can return from the active invocation
that lexically owns it.

``` js
find: (items) => {
    items.each(item) {
        if(item.valid) {
            ^item
        }
    }

    null
}
```

An attempted non-local return after its home activation has already
finished is an error.

## `null`

There is exactly one absence value:

``` js
null
```

A missing slot is **not** `null`; attempting to read a missing slot is
an error.

`null` is itself an object and participates in the ordinary object
model.

## Value identity

`===` represents semantic identity and is not overridable.

Immutable value objects such as numbers and strings have identity
derived from their value:

``` js
1 === 1                    // true
"hello" === "hello"        // true
("hel" + "lo") === "hello" // true
```

Ordinary mutable objects have individual identity:

``` js
a: { x: 1 }
b: { x: 1 }

a === a  // true
a === b  // false
```

`==` is semantic/value equality and may be customized independently.

Strings are immutable. Mutable text-building facilities can be provided
by separate objects rather than making `String` itself mutable.

## Object state

Objects begin open.

Core object behavior includes operations conceptually equivalent to:

``` js
object.close()
object.freeze()
object.removeSlot("name")
```

-   **Open:** slots may be created, modified, or removed.
-   **Closed:** existing slots may be modified, but the object's
    structure cannot change.
-   **Frozen:** neither structure nor slot values may change.

`removeSlot` only operates on local slots. It never deletes through
delegation.

## Expression sequencing

Newlines and semicolons separate expressions:

``` js
x: 10
y: 20
```

or:

``` js
x: 10; y: 20
```

Commas are reserved for list-like syntax such as arguments and
parameters:

``` js
add(10, 20)
```

They are not general expression separators.

There is no JavaScript-style automatic semicolon insertion.

## Evaluation order

Evaluation is strict and left-to-right unless a construct is explicitly
lazy.

``` js
foo().bar(a(), b())
```

evaluates the receiver first, followed by arguments from left to right.

Lazy boolean operations may avoid evaluating their right-hand side.

## Modules and the prelude

There is no special global-variable category.

Each module executes in its own context object, and top-level bindings
are slots of that context.

A shared standard prelude provides common language facilities. The
prelude is frozen: modules may read its bindings but cannot mutate them.

A module can explicitly shadow a prelude binding by creating a local
slot:

``` js
Object: myObject
```

The standalone CLI installs `print` only in its initial entry context. It is
not a standard prelude binding and is not automatically available in imported
SOURCEs or MODULE initializers. Pass an output callable explicitly when another
source needs it; see [Modules and Imports](docs/guide/06-modules-and-imports.md#passing-cli-output-to-an-imported-source).

## What is intentionally not in the core

The core language does not introduce constructs such as:

``` text
class
extends
new
var
let
const
function
async
await
for
undefined
try
catch
throw
finally
```

Some familiar syntax may eventually exist as syntactic sugar, but it
should lower to the smaller semantic core rather than introduce parallel
mechanisms.

## Developing Protos from source

The published Native artifact above is the recommended first-run path on its
supported target. If you are developing the Protos implementation itself,
build the current checkout with:

```sh
mvn package
```

Then run the canonical hello-world example:

```sh
bin/protos protos/examples/hello-world.protos
```

With no arguments, `bin/protos` starts the REPL. Source can also be evaluated
directly:

```sh
bin/protos -e 'print("Hello, Protos!")'
```

A workspace whose current directory contains the selected `package.toml` and
canonical non-stale `protos.lock` (with no legacy `protos.toml` entry) can execute an explicit root-package logical
module through the package-backed resolver:

```sh
bin/protos run Main arg1 arg2
```

`run` does not assume a default `Main` module and does not read an entry name
from manifest schema v1. The logical entry is required explicitly; only the
arguments after it become `process.args()`.

Bundled developer tools such as the Package Tool and Test Tool are under active
development. Their live work/status is coordinated through
[GitHub Issues](https://github.com/protoslang/protos/issues) and the
[`Protos Development` Project](https://github.com/orgs/protoslang/projects/1);
durable implementation and closure history remains recorded in
[`docs/project/registries/IMPLEMENTATION_STATUS.md`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/registries/IMPLEMENTATION_STATUS.md).

## Native Image

See [external-library CI interoperability](tools/ci_interop/README.md) for
the shared compiled JVM build, independent foreign-provider partitions, and
isolated JVM and Native consumers of the exact CI producer artifacts.

Protos can also be built as a GraalVM Native Image:

``` sh
make build-native
```

The resulting executable is written to:

``` text
target/native/protos
```

Native Image and JVM builds use the same GraalVM devcontainer and root
Makefile. Native build and test targets remain explicit; they are not part
of ordinary JVM tests or release publication.

To rebuild the Native Image and run its regression suite:

``` sh
make test-native
```

The Native executable is an ahead-of-time compiled GraalVM Native Image host
whose Truffle runtime performs guest JIT compilation. The Native regression
suite verifies the CLI, guest execution, the Test Tool, and DAP, and the Native
regression and distribution gates require successful Tier-2 compilation of both
the Bytecode DSL root family and the builtin-call root family; a
fallback-runtime marker or a compilation failure fails the gate. Historically,
an interim interpreter-only fallback (PLAT045) was used while
[oracle/graal#14579](https://github.com/oracle/graal/issues/14579) blocked
Bytecode DSL compilation in Native Image; that policy is superseded.

The installed Native executable also integrates the generic FFM provider, so
public `std:ffi` and `std:sqlite` programs run with an explicit host library
authorization such as `--allow-library sqlite3=libsqlite3.so.0` and no
provider JAR; see the
[FFM provider guide](docs/guide/interop/ffm-provider.md).

## Learn Protos

-   [Try Protos](docs/guide/00-try-protos.md) — start with the self-contained
    Native release on its supported target, the Dev Container, or the portable
    JVM compatibility fallback.
-   [Programming guide](docs/guide/README.md) — conceptual explanations and the
    mental model behind Protos. Start with
    [your first program](docs/guide/first-program.md), with expected output
    and exercises.
-   [The `protos` command line](docs/guide/tools/cli.md) and the other
    [toolchain guides](docs/guide/README.md#toolchain-guides) — program
    execution, formatter, linter, language server, Package Tool, Test Tool,
    and Native/JVM differences.
-   [Standard Library guides](docs/guide/library/README.md) — using `std:`
    modules, including [HTTP](docs/guide/library/http.md),
    [explicit networking](docs/guide/library/networking.md),
    [TLS](docs/guide/library/tls.md),
    [JSON](docs/guide/library/json.md), [TOML](docs/guide/library/toml.md),
    [CSV](docs/guide/library/csv.md), [URI](docs/guide/library/uri.md),
    [I/O helpers](docs/guide/library/io.md),
    [Markdown](docs/guide/library/markdown.md), [XML](docs/guide/library/xml.md),
    [HTML](docs/guide/library/html.md),
    [source analysis](docs/guide/library/source.md),
    [linear algebra](docs/guide/library/linear-algebra.md),
    [terminal screens](docs/guide/library/terminal.md), and
    [semantic widgets and terminal dialogs](docs/guide/library/ui.md).
-   [Test Tool](docs/guide/tools/test-tool.md) — running and registering
    Protos test corpora and explicitly selected external package projects;
    the [pricing project walkthrough](protos/examples/modules/public-module-pricing/README.md#testing-the-package)
    demonstrates named groups, captured output and per-Case capabilities.
    These guides describe the current source checkout; an older installed
    release may not support all documented options.
-   [Embedding Protos in Java](docs/guide/embedding/java.md) and
    [foreign interoperability](docs/guide/interop/README.md) — Java
    embedding and external Java providers on the portable JVM, plus the
    integrated FFM provider of the installed Native executable.
-   [Executable tutorials](protos/tutorials/README.md) — small progressive
    `.protos` programs that are exercised by CLI regression coverage where
    applicable, including [terminal and UI lessons](protos/tutorials/19-terminal-and-ui/README.md)
    with explicit manual invocation requirements.
-   [Examples](protos/examples/README.md) — task-oriented cookbook programs.
-   [Design philosophy](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/history/protos-docs-2026-11-15/docs/design/PROTOS_DESIGN_PHILOSOPHY.md) — the
    non-normative principles behind language and architecture choices.
-   [Protos Development Project](https://github.com/orgs/protoslang/projects/1) —
    derived live status/scheduling dashboard; priority and roadmap are advisory planning metadata.
-   [Implementation registry](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/registries/IMPLEMENTATION_STATUS.md) — durable
    implementation inventory and closure evidence.

## Contributing

Contributions are welcome, including AI-assisted and fully AI-generated
contributions. Protos evaluates changes by correctness, design coherence,
review, and validation evidence rather than by who or what typed the code.

See [CONTRIBUTING.md](CONTRIBUTING.md) for the contribution workflow, review
expectations, and the project's AI-assisted development policy.

## Community

-   [GitHub Discussions](https://github.com/protoslang/protos/discussions) —
    questions, ideas, design exploration, introductions, and show-and-tell.
-   [GitHub Issues](https://github.com/protoslang/protos/issues) —
    reproducible bugs and scoped actionable work.
-   [Reddit — r/Protos](https://www.reddit.com/r/Protos/) —
    community discussions, questions, examples, experiments, and announcements.
-   [X — @ProtosLang](https://x.com/ProtosLang) —
    release announcements, project updates, and technical highlights.
-   [Roadmap](ROADMAP.md) — a short, human-facing `Now / Next / Later` view of
    project direction.
-   [Support](SUPPORT.md) — where to ask for help and what information is useful.
-   [Accessibility](ACCESSIBILITY.md) — accessibility priorities, known
    limitations, and how to report barriers in Protos documentation and tools.
-   [Code of Conduct](CODE_OF_CONDUCT.md) — expectations for project spaces.
-   [Security policy](SECURITY.md) — how to report security-sensitive problems.

If you are not sure whether something is a bug, proposal, or question, start in
Discussions.

## Current specification

The normative Core v0.1 specification is modular. `PROTOS_GRAMMAR.md` owns
lexical/syntactic rules and mandatory lowering; `PROTOS_LANGUAGE_SPEC.md` is the
core language overview and compatibility/navigation surface; primary semantic
owners live under `semantics/`, `concurrency/`, and `io/`.

`runtime/ABSTRACT_RUNTIME.md` is an informative, non-normative execution model
and pseudocode aid. It must remain aligned with the normative owners but does
not independently define observable Protos behavior.

## License

Protos is licensed under the Adaptive Public License 1.0 (APL-1.0), an
OSI-approved open-source license. The complete Protos-specific license,
including the completed Exhibit A, is in [LICENSE.TXT](LICENSE.TXT).

Programs written in Protos are not automatically governed by the APL
merely because they are compiled or run using Protos.

Independent modules or plugins may use separate licenses when they
qualify as Independent Modules or Larger Work components under the APL.

For the project goals and alternatives considered when choosing the license, see
[Why Protos uses APL-1.0](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/governance/LICENSING_RATIONALE.md). This explanation
is non-normative; `LICENSE.TXT` remains the authoritative license text.

## Specification Status

Version 0.1 remains a draft, but the major semantic decisions currently tracked by the design are specified. The normative specification modules are periodically audited for single ownership and consistency; the informative runtime pseudocode is kept aligned with those normative owners.

## Recent Design Decisions

- Structured concurrency is strict at task-scoped asynchronous execution boundaries: ordinary synchronous activations do not create nested concurrency scopes, while an owning asynchronous computation waits for its task-backed children on terminal completion and cancels then drains them during error/cancellation unwind. Core exposes no `Future.detach()` operation.
- `Future.then` is part of the standard Core v0.1 Future protocol and flattens nested Futures.
- Bracket access is ordinary `at` / `atPut` protocol sugar.
- Invocation arguments support defaults, rest capture, spread, and reflective `args`.
- `()` is polymorphic invocation syntax.
- Ordinary prototypes inherit default construction from `Object`: create a child object, send `init(...args)`, and return the instance.
- Alternative constructors are ordinary named messages.
- `...` is contextual structural syntax for rest capture, argument spread, and slot composition.


## Resource Lifetime

- Deterministic destructors are not part of Core v0.1.
- External resources are released through explicit protocols such as `close()`.
- The runtime provides unwind-safe `ensure` semantics for normal completion, `^`, and error unwind.
- GC finalization is not considered a reliable resource-management mechanism.


## Numeric Model

- `Number` is the common numeric prototype.
- `Integer` is the single Core exact-integer family and is semantically arbitrary precision.
- `Float` is a separate IEEE binary64 numeric specialization.
- Core has no width-specific integer families or prelude bindings.
- Width/range-specific representations belong to explicit binary, interop, or future FFI boundaries rather than ordinary Core arithmetic.
- Bit operations belong naturally to integer protocols.
- Endianness belongs to binary encoding/decoding, not to the numeric value itself.
- Float literals require digits after the decimal point; `2.` is not a valid float literal.


## Text and Binary Data

- `String` represents abstract Unicode text.
- `Bytes` represents raw byte sequences.
- Character encodings such as UTF-8 or UTF-16 are separate protocol objects/concepts.
- Encoding and decoding are explicit operations.
- A String's internal storage format is not part of its language-level semantics.


## String Semantics

- `String` is immutable.
- `String.size` and `String.at` operate on Unicode scalar values.
- Extended grapheme segmentation is a separate Standard Library capability;
  byte access remains explicit through encoding and `Bytes` protocols.
- `StringBuilder`-style objects handle efficient mutable text construction.
- `Bytes` is mutable.
- Encoded text representations may be first-class objects and define their own mutability through protocol support such as `atPut`.


## Maps and Hashing

- `Map` uses `==` plus `hash`.
- `IdentityMap` uses `===` plus non-overridable semantic identity hashing.
- Core exposes no standard `Object.identityHash()` selector.
- Equal keys must have equal hashes.
- Hash/equality behavior must remain stable while a key is stored.
- Mutable objects may be keys when the state relevant to hash/equality remains stable.
- Missing-key indexed lookup signals an error rather than returning `null`.
- Maps preserve insertion order.
- Ordinary hashes need not be stable across process executions.

## Equality and Comparison Results

The standard equality and comparison protocol is Boolean-valued:

```text
==  !=  <  <=  >  >=
```

These operations return canonical `true` or `false`, or signal an error. The language never interprets arbitrary objects as truthy comparison results.

This also means `Map` can rely directly on `==` without introducing a separate key-equality convention.

## Numeric Equality and Identity

Numeric `==` compares mathematical numeric value across `Integer` and `Float` without requiring coercion:

```js
1 == 1.0               // true
```

The comparison must not create false equality through lossy conversion.

Numeric `===` is stricter and includes the semantic numeric family:

```js
1 === 1.0               // false
```

Float NaN and signed-zero equality/identity behavior is defined explicitly
below.

## Float NaN Semantics

`NaN` is a special semantic `Float` value, not a singleton language object like `null`.

```js
nanA == nanB    // false
nanA === nanB   // true
```

IEEE NaN payloads and host-level representations are treated as representation details unless inspected through an explicit low-level protocol.

Core v0.1 does not require `NaN` or infinity literals. Standard Float protocol may expose values such as `Float.nan`, `Float.infinity`, and `Float.negativeInfinity`.

## Float Signed Zero

Signed zero follows IEEE-style numeric equality while remaining visible to semantic identity:

```js
0.0 == -0.0    // true
0.0 === -0.0   // false
```

The sign bit is therefore part of Float semantic identity, unlike NaN payload differences.

## Parameter Names

Parameter names in a closure signature must be unique. Duplicate required/default parameter names and collisions with the rest parameter are rejected before execution.

## Symbolic Operator Surface

Protos accepts only its fixed standard/reserved symbolic spellings:

```text
=>  =  ==  ===  !=  !==  <=  >=  &&  ||
+   -  *   /   %   <   >   !   ^
```

There is no arbitrary custom symbolic binary operator syntax. A maximal symbolic
run that is not one of those exact spellings is a lexical error rather than a
sequence of shorter operators. For example, `@`, `|>`, `!!`, `^^`, `--`, `-!`,
and `!-` are invalid source spellings.

Ordinary named messages/calls remain available for user-defined behavior, and
`Object.alias` does not make unsupported symbolic spellings valid source
operators.

## Malformed Text Decoding

Text decoding is strict by default:

```js
bytes.decode(UTF8)  // malformed input signals an error
```

Loss-tolerant decoding must be requested explicitly, for example with a replacement policy:

```js
bytes.decode(UTF8, ReplaceInvalid)
```

The exact standard policy names remain a library detail.

## Standard Encodings

Core v0.1 requires these first-class encoding objects:

```text
UTF8
UTF16LE
UTF16BE
UTF32LE
UTF32BE
ASCII
Latin1
```

Additional encodings belong to the standard library or optional modules. Endian-unspecified `UTF16`/`UTF32` are not Core aliases; if provided later, their BOM and endianness rules must be explicit.

## Dynamic Error Handling

Core v0.1 installs dynamic handlers through the standard Error protocol:

```js
IOError.handle(
    () => {
        riskyOperation()
    },
    (error) => {
        recover(error)
    }
)
```

The receiver selects the Error prototype to match. `handle` uses ordinary
prototype-chain matching and unwinding semantics; the expression evaluates to
the protected result on success or the handler result when a matching Error is
handled.

## Futures and Concurrency

Core v0.1 defines cooperative Future cancellation:

```js
future.cancel()
```

Cancellation never means unsafe forced termination; normal unwinding and `ensure` cleanup still apply.

Unhandled task errors are stored by the Future and re-signaled when a consumer executes:

```js
future.value()
```

Handlers inside the task apply during task execution; handlers surrounding `future.value()` apply when a stored failure is observed.

Future completion also establishes a visibility boundary: effects performed before completion are visible after that completion is observed through `future.value()`. Shared mutable state otherwise requires explicit synchronization for correct concurrent access.


## Core Reflection

Core v0.1 exposes a small reflective protocol:

```js
object.hasSlot("name")
object.slotNames()
object.slotValue("name")
object.parent()
```

The slot operations inspect only slots local to the receiver; they never perform delegated lookup. Normal member access continues to use delegation.

`Object.parent()` signals an error because `Object` is the unique structural root and has no parent.
