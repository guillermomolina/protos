# Standard Library guides

These guides explain selected `std:` modules that ship with Protos. They are
non-normative: each module's own doc comments under
[`protos/lib/`](../../../protos/lib/) describe its exact contract, and the
specification under [`spec/`](../../../spec/) wins over any guide prose.

The Standard Library is Protos source distributed with the toolchain. A few
source-backed modules (for example `std:math/math`, `std:interop`,
`std:runtime`, and `std:inspect`) also use a private native facility that the
runtime hands to that module alone; it is never part of the module's surface.

Importing a module never grants authority, but modules differ in whether they
need authority that already exists:

- Almost every module requires none. A module that writes text, reads a time,
  or touches a file does so only through a value you pass to it. The HTTP
  modules likewise use only the duplex or `TcpListener` you pass them; real TCP
  needs a `network` that only an authorized host provisions (see
  [HTTP/1.1](http.md)).
- `std:network/resolvers` exports the authority-free `Resolver` protocol and
  `ResolutionError`. Resolving names needs a `resolver` capability that only an
  explicit host grant provisions, independently of `network`; see
  [Name resolution is a separate capability](../11-process-io-filesystems-and-authority.md#name-resolution-is-a-separate-capability)
  and [Explicit networking and name resolution](networking.md).
- `std:tls/client` holds no network authority and has no default trust: you
  pass it a connected duplex and an explicit `Trust`; see [TLS client](tls.md).
- `std:sqlite` acquires no authority by import; `openMemory()` and `openFile()`
  require the host-authorized `ffi:sqlite3` provider. See [SQLite](sqlite.md)
  and the [persistent transactions tutorial](../../../protos/tutorials/12-system-resources/07-sqlite-durable-transactions.protos).
  Application developers who want SQLite should use `std:sqlite`; use
  [`std:ffi`](ffi.md) only to declare your own supported C functions.
- `std:inspect` requires authority the host must already have granted to the
  Context (the `protos.Inspect` option). Without it, the import itself signals
  an ordinary `Error`; importing never creates that authority.

`std:runtime` answers portable, semantic facts with a specified shape.
`std:inspect` answers internal diagnostics whose text is implementation-specific,
may change between versions, and may be unavailable on some runtimes.

## Importing a module

Every module is imported by its exact `std:` path and bound to a name:

```protos
Regex: import("std:regex/regex")
SemVer: import("std:semver/sem_ver")
Interop: import("std:interop")
```

There is no wildcard import and no package-level re-export: `std:datetime` alone
is not a module; import `std:datetime/date`, `std:datetime/instant`, and so on.

## Guides

| Guide | Modules | Use it for |
|---|---|---|
| [Numeric arithmetic and roots](../05-values-identity-equality-and-collections.md#working-with-integer-float-fraction-and-complex) | `std:math/math`, `std:math/integer` | `Math.sqrt(value)` over Numbers, and exact Integer algorithms (`gcd`, `lcm`, `factorial`, `pow`, `powMod`) |
| [Vectors and matrices](linear-algebra.md) | `std:math/linear_algebra` | Dense numeric `Vector` and `Matrix` values with exact shapes and a fixed contraction order |
| [Array algorithms](../05-values-identity-equality-and-collections.md#core-collections-and-standard-library-algorithms-are-different-layers) | `std:collections/array` | Copy/edit operations `append`, `concat`, `slice`, `insertAt`, `removeAt`, `reverse` that answer new Arrays, and `sort` with a default `<` comparator |
| [Directed Integer ranges](../05-values-identity-equality-and-collections.md#directed-integer-ranges) | `std:collections/range` | Compatibility module re-exporting the Core Prelude `Range` and `InvertedRange` prototypes, with `each`, `eachStep`, `invert`, and `reverse` over unbounded Integers |
| [Regular expressions](regex.md) | `std:regex/regex` | Portable, linear-time pattern matching, captures, replacement, and splitting |
| [Dates, times, and durations](datetime.md) | `std:datetime/*` | Civil dates and times, instants, fixed offsets, durations, periods, ISO 8601 and RFC 3339 text |
| [Structured logging](logging.md) | `std:logging/*` | Explicit loggers, levels, structured fields, text/JSON/colored formatting, and sinks |
| [Text styling and encodings](text.md) | `std:text/*` | Styled text, ANSI rendering, color-mode policy, and UTF-8/UTF-16/Latin-1 helpers |
| [Strict JWT authentication](jwt.md) | `std:auth/jwt` | Explicit-policy, explicit-time HS256 compact JWT issue/verify with authenticated JSON claims |
| [Binary Base64url](text.md#binary-base64url-codec) | `std:text/base64url` | Canonical, unpadded RFC 4648 binary-to-ASCII conversion of genuine Bytes |
| [Cryptography: SHA-256 and HMAC-SHA256](crypto.md) | `std:crypto/sha256`, `std:crypto/hmac_sha256` | Distinguish unkeyed digests from complete 32-octet keyed authentication, with exact Bytes and explicit key custody |
| [Markdown semantic parsing](markdown.md) | `std:markdown` | CommonMark 0.31.2 and selected published GFM parsing into mutable semantic trees |
| [XML processing](xml.md) | `std:xml/xml` | DTD-free namespace-aware XML trees, queries, incremental events, serialization, and borrowed text adapters |
| [Source analysis](source.md) | `std:source/lexer`, `std:source/highlight`, `std:source/parser` | Lossless pieces, presentation runs and written Surface ASTs |
| [Structured HTML](html.md) | `std:html` | Composing frozen HTML node data with tag constructors and rendering it to compact, escaped HTML within deterministic limits |
| [Semantic versions](semver.md) | `std:semver/sem_ver` | Strict Semantic Versioning 2.0.0 parsing, formatting, equality, and precedence |
| [HTTP/1.1](http.md) | `std:http/server`, `std:http/host`, `std:http/client`, `std:http/router`, `std:http/url_client` | One request on a supplied duplex, continuous hosting on an owned `TcpListener`, one client exchange on a supplied duplex, authority-free route dispatch, and one URL request from explicit capabilities |
| [Explicit networking and name resolution](networking.md) | `std:network/resolvers` | Host-granted `resolver` lookups, choosing an `IpAddress`, and connecting to a numeric `IpEndpoint` |
| [Command-line specifications](cli.md) | `std:cli/command_line` | Named-parameter options and positionals, command trees, argument parsing, and help text |
| [TLS client](tls.md) | `std:tls/client` | Authenticating a connected duplex with explicit trust and the original hostname |
| [SQLite](sqlite.md) | `std:sqlite` | Memory/file connections, manual transactions, native lock waits, prepared parameters and copied rows over the authorized FFM provider; examples: [durable transactions](../../../protos/examples/ffi/sqlite-durable.protos), [numeric queries](../../../protos/examples/ffi/sqlite-prepared-numeric.protos), [copied TEXT/BLOB values](../../../protos/examples/ffi/sqlite-copied-values.protos) |
| [Native C declarations](ffi.md) | `std:ffi` | Public ABI descriptors, ordinary Closure bindings, output parameters and owned-resource release over an explicitly authorized provider |
| [Explicit foreign operations](interop.md) | `std:interop` | `invoke`, `instantiate`, `readMember`, and `writeMember` on foreign values |
| [Runtime metadata](runtime.md) | `std:runtime` | Four read-only String fields: `implementation`, `implementationVersion`, `engineVersion`, `platform` (no Context mode) |
| [Runtime inspection](inspect.md) | `std:inspect` | Host-authorized diagnostics of value representations, Closures, Bytecode and Truffle trees |

## Runtime facts versus inspection

`Runtime: import("std:runtime")` and `Runtime.info()` require no special
authority. `info()` returns a fresh frozen snapshot with exactly four
String slots: `implementation`, `implementationVersion`, `engineVersion`,
and `platform`. It does **not** expose an execution or debugging mode.
See the [runtime guide](runtime.md) and the executable
[`info.protos` example](../../../protos/examples/runtime-introspection/info.protos).

In contrast, `Inspect: import("std:inspect")` requires explicit host
authorization; even importing the module fails without it. For standalone
use, launch the existing example from the product repository root:

```sh
bin/protos --inspect protos/examples/runtime-introspection/inspect.protos
```

This is a diagnostic API, not a portable representation or JIT-status
API. See the [inspection guide](inspect.md) and the
[`inspect.protos` example](../../../protos/examples/runtime-introspection/inspect.protos).

The math entries above describe the **current `main` source**, not the
feature set of the previously published Protos 0.3.312 artifacts. The next
distribution will establish its own release-specific module availability.

## Native and portable JVM distributions

Modules included in Native and portable JVM builds from the same source
revision are written in Protos, sometimes over a private native facility,
and follow the same published semantic contracts. The one exception is
`std:inspect`: its public contract is the same in both, but its
diagnostic text is implementation-specific, and a physical representation it
describes may be unavailable on a given runtime, in which case the operation
signals an ordinary `Error` (see [Runtime inspection](inspect.md)):

- **Native Linux x86_64** — a self-contained executable for Linux x86_64 with
  dynamic glibc 2.39 or newer. It needs no external JDK. Its Truffle runtime
  performs guest JIT compilation, subject to the Native runtime contract.
  `std:runtime` deliberately reports which distribution is running through its
  `platform` field.
- **Portable JVM** — runs on the supported external runtime, GraalVM
  25.6.5.1 (JDK 25.0.5.1), with the optimizing runtime and guest JIT.

Both distributions execute the same Standard Library modules and support guest
optimization, each under its own runtime contract.

`std:regex` depends on Unicode property data. Since Protos 0.3.312 that data is
embedded in the Native executable, so `import("std:regex/regex")` works in both
distributions.

The modules whose usefulness depends on the host are `std:interop`, `std:ffi`
and `std:sqlite`. The portable JVM accepts external provider JARs through
`--foreign-provider-path`; the installed Native executable has an integrated
generic FFM provider instead and loads no external Java providers.
`std:interop` operates on supported foreign values from whichever provider the
host makes available, including the integrated Native provider. `std:ffi` and
`std:sqlite` additionally require an explicit host native-library
authorization (`--allow-library alias=target`) in both distributions; importing
these modules grants no native authority. See
[Explicit foreign operations](interop.md) and the
[public `std:ffi` guide](ffi.md).

See [Try Protos](../00-try-protos.md) for downloading and running either
distribution.

## Other `std:` modules

Further modules exist under [`protos/lib/`](../../../protos/lib/) (for example
`std:json`, `std:toml`, `std:csv`, `std:collections`, `std:io`,
`std:uri`, and `std:test`). Their doc comments are the current
reference; they have no dedicated guide yet. Collection behavior is covered in
[chapter 05](../05-values-identity-equality-and-collections.md) and Process
streams in [chapter 11](../11-process-io-filesystems-and-authority.md).
