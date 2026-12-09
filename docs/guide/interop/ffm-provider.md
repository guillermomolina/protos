# The generic FFM provider (`ffi:`)

> **Status:** Non-normative developer guide. The provider operations
> described here are external support machinery, not the public `std:ffi`
> library implemented in Protos. Applications declaring C functions
> and typed native memory should start with the
> [public `std:ffi` guide](../library/ffi.md). This guide remains useful for
> authors of the generic backend and for its private support operations.
>
> A `std:ffi` declaration such as `FFI.bind` or
> [`FFI.bindVariadic`](../library/ffi.md#explicit-variadic-calls) is the
> generic public way to describe a C function; this guide describes how the
> provider implements such declarations, including the portable JVM JAR versus
> the integrated Native provider and Native signature registration.

The FFM provider (`providers/ffm`) is a generic I085 provider that calls C
functions of host-authorized shared libraries through the Java 25 Foreign
Function and Memory API. Unlike the `java:`, `inventado:`, and `oslib:` test
fixtures, it is a real artifact. The same generic backend has two delivery
forms: on the **portable JVM** it is a separately built external JAR loaded
with `--foreign-provider-path`; in the installed **Native Image** executable it
is integrated, with no JAR and no dynamic Java loading (see
[Native Image: integrated provider](#native-image-integrated-provider)). See also the provider's own
[README](../../../providers/ffm/README.md).

> **Warning.** Validation catches wrong arities, kinds, ranges, NUL bytes, and
> stale references, but it cannot check that a declared signature matches the
> C function. A wrong declaration can corrupt memory or terminate the
> process. Native code runs in process with full process authority; Protos
> `Filesystem` does not confine it.

Contents:

1. [Architecture](#architecture)
2. [Requirements](#requirements)
3. [Build the provider JAR](#build-the-provider-jar)
4. [Authorize and run](#authorize-and-run)
5. [Protos-first flow](#protos-first-flow)
6. [ABI descriptors and operations](#abi-descriptors-and-operations)
7. [A first call: the SQLite version](#a-first-call-the-sqlite-version)
8. [Output parameters](#output-parameters)
9. [Owned resources](#owned-resources)
10. [Borrowed memory](#borrowed-memory)
11. [Errors](#errors)
12. [Registration (I085)](#registration-i085), [trust boundary](#trust-boundary),
    [resources and borrowed memory](#resources-and-borrowed-memory) (reference)
13. [Security and limits](#security-and-limits)
14. [Relationship to `std:ffi` and `std:sqlite`](#relationship-to-stdffi-and-stdsqlite)

Executable material: the tutorials
[`07-ffi-provider-basics.protos`](../../../protos/tutorials/08-language-interactions/07-ffi-provider-basics.protos)
and
[`04-ffi-ownership-and-borrows.protos`](../../../protos/tutorials/12-system-resources/04-ffi-ownership-and-borrows.protos),
and the examples in [`protos/examples/ffi/`](../../../protos/examples/ffi/README.md).

Public application examples using only the supported `std:ffi` surface are
[`sqlite-version-public.protos`](../../../protos/examples/ffi/sqlite-version-public.protos),
[`sqlite-complete-public.protos`](../../../protos/examples/ffi/sqlite-complete-public.protos)
and
[`sqlite-numeric-query-public.protos`](../../../protos/examples/ffi/sqlite-numeric-query-public.protos).


## Architecture

```text
Protos application -> std:ffi (ordinary descriptors, Closures, Arrays)
    |
    | private operations on import("ffi:sqlite3")
    v
Generic FFM provider operations (I144)
    |
    +-- portable JVM: external provider JAR, loaded with
    |   --foreign-provider-path through the I085 provider SPI
    +-- installed Native: integrated provider, no JAR,
    |   finite registered physical signature set
    v
Java 25 Foreign Function & Memory API
    |
    v
Host-authorized native libraries (for example libsqlite3.so.0)
```

- On the portable JVM the provider is **external and optional**. It is not
  part of `lib/protos.jar` and is not shipped in the portable distribution;
  you build it separately against the distribution's public SPI. The installed
  Native executable contains the integrated form instead.
- The JAR carries **no embedded authorization**. Whether it runs at all, and
  which libraries it may load, is decided by the host at start-up.
- The distributable provider accepts any logical alias matching
  `[A-Za-z_][A-Za-z0-9_]{0,127}`, but **no library is authorized by
  default**, `sqlite3` included. The host maps each alias to one native
  target with `--allow-library alias=target` (CLI) or the provider option
  `library.<alias>` (embedding). A target is an exact load name such as
  `libsqlite3.so.0` or an absolute path; both are passed unchanged to the
  operating-system loader. File names and paths in an import are refused by
  ordinary import resolution.
- `std:ffi` is the public Protos layer. Importing it grants no authority;
  the members of `ffi:sqlite3` remain provider-private operations.

## Requirements

- Linux x86-64 (LP64); other platforms are rejected on first use;
- portable JVM only: JDK 25 (to build the JAR and to run the portable CLI);
- the portable JVM distribution with the external provider JAR, or the installed
  Native Image executable, which integrates the same provider (see
  [Native Image: integrated provider](#native-image-integrated-provider));
- for the SQLite examples, a shared SQLite library reachable by the native
  loader as `libsqlite3.so.0` and authorized with
  `--allow-library sqlite3=libsqlite3.so.0`.

## Native Image: integrated provider

The installed Native Image `protos` executable contains this same generic
provider; no provider JAR is loaded or needed:

```sh
protos --allow-library sqlite3=libsqlite3.so.0 app.protos
```

- The operating system must provide `libsqlite3.so.0` (or whichever library is
  authorized). Java, GraalVM and a separate Protos FFM provider JAR are not
  needed. No third-party C library is bundled into or linked by `protos`.
- The current Native CLI activates the integrated provider through
  `--allow-library`; activation without host options is host policy.
  Authorization alone loads nothing: a library is loaded only on acquisition
  of its `ffi:<alias>` module, from the exact authorized target. Native memory
  operations can acquire a provider session without acquiring any library.
- `--foreign-provider-path` is refused by the Native executable: it never loads
  Java code dynamically and never falls back to the JVM.
- Native Image uses the N1 finite set of exact physical signatures registered
  in the image. Admission includes carriers and recursive aggregate structure,
  including physical padding. Signed/unsigned types share carriers where
  appropriate; layout nominal identity remains independent. An independently
  host-authorized library can reuse a shape registered for another integration.
  A missing registration signals an ordinary `Error` before linking or C entry,
  without an ABI fallback. The JVM admits valid signatures its linker supports.
- The maintained catalog is in
  [reachability metadata](../../../src/main/resources/META-INF/native-image/com.guillermomolina/protos/reachability-metadata.json)
  and [FfmTypes](../../../providers/ffm/src/main/java/com/guillermomolina/protos/ffm/FfmTypes.java).
  These are physical registrations, not a built-in library allowlist.
- Linux x86-64 LP64 only. Verified structs and unions by value are supported;
  Native calls additionally require exact signature registration. Variadic
  functions are callable only through explicit `std:ffi` variadic declarations
  ([Explicit variadic calls](../library/ffi.md#explicit-variadic-calls)), and
  on Native only with their registered promoted shape and exact
  variadic boundary. No native
  callbacks/upcalls, inferred variadic call shapes, C++ class ABI or native
  sandboxing.

## Build the provider JAR

1. Build the portable distribution:

   ```sh
   make dist
   ls target/distributions/
   ```

   The archive is named after the project version in `pom.xml`, as
   `protos-<version>-posix-jvm.zip`. Use the name actually listed; do not
   guess it.

2. Compile the provider against that distribution:

   ```sh
   python3 dist/build_ffm_provider.py \
       target/distributions/protos-<version>-posix-jvm.zip \
       --output target/ffm-provider
   ```

   [`dist/build_ffm_provider.py`](../../../dist/build_ffm_provider.py)
   accepts the ZIP or an extracted installation directory, compiles
   `providers/ffm/src/main/java` with `javac --release 25` against the
   distribution's `lib/protos.jar` and the official GraalVM Native Image SDK API JAR of the same distribution's
   `lib/runtime/` (the single JAR containing `org.graalvm.nativeimage.ImageInfo`).
   That JAR is a compile-time dependency only: the provider JAR contains no GraalVM
   class, and the installed Native executable requires neither Java nor GraalVM. It adds the provider's `META-INF/services`
   descriptor, and writes only `protos-ffm-provider.jar` into `--output`. The
   distribution is never modified.

## Authorize and run

Building the JAR authorizes nothing. Each run authorizes, separately, the
provider and each native library it may load:

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar \
    --allow-library sqlite3=libsqlite3.so.0 \
    program.protos
```

Several libraries use distinct aliases under the same provider:

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar \
    --allow-library sqlite3=libsqlite3.so.0 \
    --allow-library zlib=/usr/lib/x86_64-linux-gnu/libz.so.1 \
    program.protos
```

```protos
sqlite: import("ffi:sqlite3")
zlib: import("ffi:zlib")
```

`--allow-library` is repeatable and must precede the file, `-e`, REPL input,
or the `run`/`debug` entry; after the input it is an ordinary
`process.args()` element. Duplicate aliases, relative paths and malformed
assignments are usage errors (exit 2). It is not available to bundled Tools.

Workspace applications (`protos run`) and debugged files (`protos debug`)
select the provider and libraries the same way:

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

- Both options may precede the subcommand or follow it, but always before the
  `run` entry or the `debug` file; the two positions are combined, and an
  alias may still be given only once. After the entry or file the same
  spellings are ordinary `process.args()` elements.
- Authorizing a library is independent of trusting the provider JAR: the JAR
  is trusted by `--foreign-provider-path`, each library by its own
  `--allow-library`, and neither implies the other or any Protos capability.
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

 An embedding host supplies the same
table through `ProtosForeignProviderConfiguration.trustedInProcess(paths)
.withProviderOptions("protos-ffm", Map.of("library.sqlite3",
"libsqlite3.so.0"))`.

Three decisions stay separate: `--foreign-provider-path` trusts the provider's
Java code; `--allow-library` authorizes one native library; Protos capability
grants (`--allow-filesystem`, `--allow-network`, ...) enable guest APIs. None
implies another.

A JAR on `CLASSPATH`, in the working directory, or inside the installation is
never discovered. Without `--foreign-provider-path`, `import("ffi:sqlite3")`
fails with an ordinary resolution Error; with the provider but without
`--allow-library sqlite3=...`, it fails with `ForeignError`
(`foreignCategory` `unauthorized-library`).

### Trusted in-process native code

An authorized library runs `TRUSTED_IN_PROCESS`. The host accepts every
effect native code can have inside the operating-system process: native file
and network access regardless of Protos capabilities, transitive dependencies
and their symbols, native initializers run by the loader, global state
observable across Actors, indefinite blocking, memory corruption from a wrong
ABI signature, and process termination. `--allow-library` is an
authorization, **not a sandbox**. Authorizing a C++ library does not make
Protos implement C++ class ABI, Qt, Boost, native callbacks, unverified
aggregate ABI or virtual methods.

## Protos-first flow

1. The host builds the JAR (`dist/build_ffm_provider.py`) and starts the
   portable JVM CLI with `--foreign-provider-path`. Registration runs only
   `providerId()` and `scheme()`: nothing native happens.
2. A program imports an authorized logical library, for example
   `import("ffi:sqlite3")`. Only now does the RootActor's session open, the
   platform get checked (Linux x86-64 LP64), and the library load. Only the
   RootActor can do this: the same import in any other Actor fails with an
   ordinary Error before any session or library load, while importing
   `std:ffi` itself stays available to every Actor.
3. Protos code builds descriptors and signatures from provider handles and
   scalars, binds symbols, and calls them. Control flow, declarations, and
   the reconstruction of Arrays and Bytes are Protos source.

```protos
sqlite: import("ffi:sqlite3")

signature: (returns, parameters) => {
    composed: sqlite.signature(returns)
    parameters.each((parameter) => { composed = sqlite.param(composed, parameter) })
    composed
}

dbType: sqlite.opaque("sqlite3")
db: sqlite.owned(dbType, "sqlite3_close_v2", sqlite.i32)
open: sqlite.bind("sqlite3_open_v2", signature(
    sqlite.i32,
    Array(sqlite.utf8z, sqlite.out(db), sqlite.i32,
          sqlite.nullable(sqlite.opaque("sqlite3_vfs_name")))))

opened: open(":memory:", 6, null)   // [status, connection]
connection: opened[1]
sqlite.release(connection)          // sqlite3_close_v2 result, unchanged
```

`out` positions consume no argument; a binding with outputs answers the
provider-private indexed value `[cResult, out0, ...]`. A non-zero C status is
returned as data.

## ABI descriptors and operations

### Descriptors

| Descriptor | C meaning | Protos side |
|---|---|---|
| `void` | no value (return only) | `null` |
| `i32` | `int` / `int32_t` | Integer in the exact signed 32-bit range |
| `i64` | `int64_t` / `sqlite3_int64` | Integer in the exact signed 64-bit range |
| `f64` | `double` | Float |
| `sizeT` | `size_t` (unsigned 64-bit) | non-negative Integer |
| `utf8z` | `const char *` input, NUL-terminated UTF-8 | String without interior NUL (input only) |
| `opaque(name)` | pointer to a C type of logical name `name` | opaque reference, never an address |
| `nullable(opaque)` | the same pointer, admitting C `NULL` | reference or `null` |
| `owned(opaque, destructorSymbol, destructorReturnType)` | pointer whose lifetime the session takes over; `destructorReturnType` is `void` or `i32` | owned reference |
| `borrowed` | pointer to memory the C library still owns (return only) | borrowed region, read only with `copy` |
| `out(type)` | `type *` output slot | no argument; value returned after the C result |
| `text` | `const char *` length-carrying input (private) | String, strict UTF-8, interior NUL allowed, length within the C `int` domain |
| `octets` | `const void *` length-carrying input (private) | String of U+0000..U+00FF, one octet per character (a private binary transport), length within the C `int` domain |
| `inputLength` | `int` length of the nearest preceding `text`/`octets` | no argument; exact octet count computed by the provider |
| `copyDestructor` | `void (*)(void *)` destructor argument | no argument; always the copy sentinel `-1` (for SQLite, `SQLITE_TRANSIENT`) |
| `out(remainder)` | `const char **` tail into the nearest preceding `utf8z`/`text` | no argument; unconsumed octet count, `null` for a NULL tail |
| `pointerType(voidPointee)` | typed data pointer (private; built by `std:ffi` from `FFI.pointer`) | pass-only pointer capability; one descriptor per pointee layout |
| `nullablePointerType(pointer)` | the same pointer, admitting C `NULL` | capability or `null` |
| `borrowedPointerType(pointer)` | the same pointer as a borrow-epoch result (return or `out` only) | epoch-governed capability |

Integers are never truncated or wrapped, and no Integer converts to a
pointer. The private input regions are fresh, non-NULL, NUL-guarded copies in
the per-call arena: they exist only during the call, so the callee must copy
them before returning (`copyDestructor`). A remainder is measured while that
input is still alive; a tail outside the input is a `ForeignError`. These
descriptors are private provider machinery for `std:sqlite`, not public
`std:ffi` descriptors. Size policies such as the 16 MiB `std:sqlite` input
bound belong to the consuming library, not to the provider.

### Operations
These `signature`, `param`, `preserving`, `bind` and `copy` operations are
**private to the I144 provider**, retained for backend authors and boundaries
that are provider-private. Protos applications should use
[`std:ffi`](../library/ffi.md) for supported C declarations.

| Operation | Purpose |
|---|---|
| `signature(returnType)` | starts a signature with no parameters |
| `param(signature, type)` | answers a new signature with one more parameter |
| `preserving(signature)` | marks a signature whose calls do not invalidate borrowed regions |
| `bind(symbol, signature)` | resolves `symbol` in the authorized library once; answers a callable binding |
| `release(owned)` | releases an owned reference now; answers the destructor's C result |
| `isLive(reference)` | whether a reference or borrowed region is still usable |
| `copy(borrowed, length)` | bounded copy of a borrowed region into an independent indexed value of octets |
| `addressOf(owned, voidPointer)` | pass-only `void` pointer capability retaining a live owned reference of this library |

Signatures are built one parameter at a time. The usual Protos-first pattern
folds an ordinary Array of descriptors:

```protos
signature: (returns, parameters) => {
    composed: sqlite.signature(returns)
    parameters.each((parameter) => {
        composed = sqlite.param(composed, parameter)
    })
    composed
}

prepare: sqlite.bind("sqlite3_prepare_v2", signature(
    sqlite.i32,
    Array(dbType, sqlite.utf8z, sqlite.i32, sqlite.out(stmt), sqlTail)))
```

The Array exists only in Protos code to make the declaration readable: it is
never passed to the provider as a foreign argument. Only descriptor handles
and scalars cross the SPI.

## A first call: the SQLite version

`int sqlite3_libversion_number(void)` needs only a return descriptor:

```protos
Assertions: import("std:test/assertions")
sqlite: import("ffi:sqlite3")

version: sqlite.bind(
    "sqlite3_libversion_number",
    sqlite.signature(sqlite.i32)
)

Assertions.require(version() >= 3000000)
```

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar --allow-library sqlite3=libsqlite3.so.0 \
    protos/examples/ffi/sqlite-version.protos
```

Success is exit status 0 with no output. This is
[`protos/examples/ffi/sqlite-version.protos`](../../../protos/examples/ffi/sqlite-version.protos).
`FFI.bind` and the other public operations belong to `std:ffi`; the examples
below retain the private I144 contract for backend documentation.

## Output parameters

C often returns a status and writes the real result through a pointer, as in
`sqlite3_open_v2(filename, &db, flags, vfs)`. Declare that position with
`out(type)`:

- an `out` position consumes **no** Protos argument: `open(":memory:", 6, null)`
  passes three arguments to a four-parameter C function;
- the provider allocates and zero-initializes each output slot for the call;
- a binding with `out` positions answers a provider-private indexed value
  `[cResult, out0, out1, ...]`, read with `result[i]` and `result.size`;
- a non-zero C result (for example `SQLITE_ERROR`) is ordinary information
  in `result[0]`, never an automatic `ForeignError`; checking it is the
  program's job;
- `std:ffi` converts that value into a fresh ordinary public Array.

## Owned resources

`owned(opaque, destructorSymbol, destructorReturnType)` hands a C object's
lifetime to the RootActor's provider session:

- every non-null owned result (return or `out`) enters the session's
  **custody before it is published** to Protos code;
- this holds even when the C function reports an error: a failed
  `sqlite3_open_v2` still yields a handle that must be released;
- `release` is **irreversible**: it marks the reference released first, then
  calls the destructor, so the destructor runs **at most once**; its C result
  is answered unchanged;
- resources still held when the session closes (the RootActor or Process ends)
  are released then, **most recent first**;
- closing the session invalidates every reference it issued;
- handle identity is per session and acquisition, **not the native
  address**: a released handle stays dead even if C reuses its address.

```protos
dbType: sqlite.opaque("sqlite3")
db: sqlite.owned(dbType, "sqlite3_close_v2", sqlite.i32)
vfsName: sqlite.nullable(sqlite.opaque("sqlite3_vfs_name"))
open: sqlite.bind("sqlite3_open_v2",
    signature(sqlite.i32, Array(sqlite.utf8z, sqlite.out(db), sqlite.i32, vfsName)))

opened: open(":memory:", 6, null)
Assertions.require(opened[0] == 0)              // SQLITE_OK
connection: opened[1]
// ... use the connection ...
Assertions.require(sqlite.release(connection) == 0)  // sqlite3_close_v2
```

Release dependants before what they depend on: finalize statements before
closing their connection. This is a low-level sequence of C calls, not a
connection library; applications can use
[`std:sqlite`](../library/sqlite.md).

`borrowed`, `preserving` and `copy` are private I144 provider machinery, not
public `std:ffi` operations. The existing public examples deliberately avoid
SQLite TEXT/BLOB readers; use the [public guide](../library/ffi.md) for the public
boundary and the
[public examples](../../../protos/examples/ffi/README.md) for supported calls.

## Borrowed memory

`sqlite3_column_text` and `sqlite3_column_blob` return pointers to memory
that SQLite still owns. Declare them with `borrowed` and copy before the
memory can change:

```text
sqlite3_column_text
        |
        v
sqlite3_column_bytes (preserving)
        |
        v
sqlite.copy(pointer, length)
        |
        v
ordinary Protos Bytes
```

```protos
columnText: sqlite.bind("sqlite3_column_text",
    signature(sqlite.borrowed, Array(stmtType, sqlite.i32)))
columnBytes: sqlite.bind("sqlite3_column_bytes",
    sqlite.preserving(signature(sqlite.i32, Array(stmtType, sqlite.i32))))

text: columnText(statement, 2)
length: columnBytes(statement, 2)
copied: sqlite.copy(text, length)

bytes: Encoding.UTF8.encode("")
index: 0
while(index < copied.size) {
    bytes.add(copied[index])
    index = index + 1
}
```

- **Epochs.** Each borrowed region belongs to the session's current borrow
  epoch. Calling any binding not declared `preserving` advances the epoch
  immediately before entering C; so do C-resource destructor calls and session
  close. Releasing an R2 native allocation root does not advance the epoch. A region
  from an earlier epoch can no longer be copied.
- **`preserving`.** It declares that a call leaves borrowed regions valid,
  as `sqlite3_column_bytes` does after `sqlite3_column_text`. It is a
  **trusted** ABI statement, not a physical check; a wrong one is as unsafe
  as a wrong C signature.
- **Bounds.** This private borrowed copy is limited to 16 MiB; it is not
  a general limit on public R2 native regions.
- **Bytes, not text.** The copy preserves octets; Java never decodes UTF-8.
  Protos code rebuilds `Bytes` (from `Encoding.UTF8.encode("")` and `add`)
  and decodes if it wants a String.
- **Zero, `NULL`, and SQL `NULL` differ.** A `borrowed` result of C `NULL`
  is Protos `null`; zero-length data copies to an empty value. In SQLite a
  `NULL` pointer can mean SQL `NULL` *or* an empty TEXT/BLOB, so code reading
  untyped columns must consult the column type (`sqlite3_column_type`)
  rather than infer SQL `NULL` from the pointer alone.

### `pzTail` of `sqlite3_prepare_v2`

`pzTail` would point into the `zSql` argument, whose `utf8z` storage belongs
to the call and is gone when it returns. It is therefore never a borrowed
region and must not be received. Declare it as an ordinary nullable pointer
parameter of a private type and pass `null` explicitly, which tells SQLite
not to write it:

```protos
sqlTail: sqlite.nullable(sqlite.opaque("sqlite3_sql_tail"))
prepare: sqlite.bind("sqlite3_prepare_v2", signature(
    sqlite.i32,
    Array(dbType, sqlite.utf8z, sqlite.i32, sqlite.out(stmt), sqlTail)))

prepared: prepare(connection, "SELECT 1", -1, null)
```

Do not declare it as `out(borrowed)` or as an opaque `out`. Recovering the
remaining SQL would have to copy it while `zSql` is alive; `std:sqlite`
instead rejects every semicolon and never reads `pzTail`.

## Errors

| Situation | Result |
|---|---|
| Provider not authorized (no `--foreign-provider-path`) | ordinary resolution Error at `import` |
| Valid alias not authorized by the host (`ffi:libc` without `--allow-library libc=...`) | `ForeignError`, `foreignCategory` `unauthorized-library` |
| Authorized target that cannot be loaded | `ForeignError`, `foreignCategory` `library-unavailable` |
| File name or path instead of an alias (`ffi:libc.so.6`, `ffi:/lib/...`) | ordinary Error |
| Wrong arity | ordinary Error, before entry |
| Wrong kind (for example an Integer for `utf8z`) | ordinary Error, before entry |
| Integer out of the declared range | ordinary Error, before entry |
| Released, closed-session, or wrongly typed reference; stale borrowed region | ordinary Error, before entry |
| Expired, released-owner, closed-session or incompatible pointer capability | ordinary Error, before entry |
| C `NULL` in a non-nullable or borrowed typed pointer result | `ForeignError`, `foreignCategory` `null-result` |
| Native symbol cannot be resolved by `bind` | `ForeignError` |
| Provider failure after entry (load, conversion) | `ForeignError` |
| `SQLITE_ERROR` or any other C status | an ordinary Integer result |
| Invalid index on a provider-private result | `ForeignError` (detected after entry, D188) |

`ForeignError` payloads never contain host objects, addresses, paths, or
stacks. The provider **cannot** turn a C crash, or the effects of a wrong
ABI declaration, into a `ForeignError`: those can corrupt memory or end the
process.

## Registration (I085)

The provider implements `ProtosForeignProviderPlugin` with id `protos-ffm` and
scheme `ffi`, listed in its own `META-INF/services` file. It uses only the
public SPI and JDK APIs. Discovery happens only on explicitly configured
provider paths. It accepts any valid logical alias; library authorization
comes exclusively from the host (`--foreign-provider-path` plus
`--allow-library`, which the CLI turns into the `library.<alias>` provider
options received through `ProtosForeignPluginEnvironment.options()`), never
from guest code and never from content packaged in the JAR, so one JAR serves
every host. The provider checks the alias against those options before it
creates any Linker or Arena for the acquisition.

The public SPI provides one optional hook for this provider,
`ProtosForeignValueOperations.acceptsExecution`, run before entry of
projected `call` and `std:interop.invoke`. It lets a provider validate the
complete argument list against a signature (arity, kinds, ranges,
nullability); refusals are ordinary Errors. Its default preserves every
existing provider ([custom providers](custom-provider.md)). Element reads have
no such hook: an invalid index on a provider result is found after entry and
is a `ForeignError`, as the general D188 rule prescribes.

## Trust boundary

`TRUSTED_IN_PROCESS` is not a sandbox. Symbols are resolved only through the
authorized library's `SymbolLookup.libraryLookup`, never through the default
or loader lookups, but the platform `dlsym` also searches that library's
dependencies (libc's `strlen` is found through `ffi:sqlite3`). There is no
symbol whitelist and none would be an isolation guarantee.

## Resources and borrowed memory

- All owned results of one call (return and `out` positions) enter custody
  before any fallible conversion: a failed conversion is a `ForeignError`, and
  the resources it could not publish are released once at session close.
- `sqlite3_prepare_v2`'s `pzTail` points into the call's own `utf8z` input,
  which dies with the call; it is never a borrowed region. The tests and
  examples declare it as a nullable opaque parameter of a private type and
  pass `null`, so it is never received.
- References are opaque, session-bound, and identified per acquisition, never
  by address. Owned references enter custody before they are published, are
  released at most once (`release`, or session close), and are rejected after
  release.
- Public typed pointers are non-Integer capabilities, not indexed regions.
  A pass-only C result has no known extent. `addressOf` retains provenance;
  an accredited extent permits `FFI.view` to provide typed indexed access.
  `FFI.assumeExtent` explicitly asserts unknown C bounds and lifetime; it
  does not physically verify an allocation or widen existing permissions.
  Allocation roots own storage; views and bounded byte slices borrow it.
  Session, source retirement and applicable borrow epochs revoke derived
  capabilities permanently. See the [public memory and projection guide](../library/ffi.md).
- Borrowed pointers (`borrowed`) are readable only through
  `copy(borrowed, length)` and only until the next non-`preserving` call. The
  SQLite pattern is: `sqlite3_column_text` / `sqlite3_column_blob`, then a
  `preserving` `sqlite3_column_bytes`, then `copy`, then rebuild `Bytes` in
  Protos from an empty `Encoding.UTF8.encode("")` and `add`. `NULL` is `null`; zero-length data copies
  to an empty value. Text is not decoded in Java.
- Invalidating operations: any call of a binding not declared `preserving`
  (the epoch advances just before entering C, so a later native failure
  never restores earlier regions; a call rejected before entry changes
  nothing), C-resource release (before the destructor runs), and session close.
  Releasing a native allocation root does not advance the epoch. `copy` is
  rejected before entry once validity is no longer accredited by the declared contract. `preserving` is
  a trusted ABI declaration, not a physical liveness check; a wrong one is as
  unsafe as a wrong C signature.
- Private borrowed copies are bounded by 16 MiB; that bound is not a
  general R2 allocation limit.
- `sqlite3_open_v2`'s `zVfs` is `const char *`. To pass `NULL`, use
  a nullable opaque pointer of a private type that no binding produces, so
  only `null` is admitted: a limited NULL-pointer adaptation, not a
  `nullable(utf8z)` extension.

## Security and limits

- `TRUSTED_IN_PROCESS` is **not a sandbox**: the C library executes inside
  the host process with all of its authority.
- A wrong ABI declaration (signature, `preserving`, destructor) can corrupt
  memory or terminate the process.
- `SymbolLookup.libraryLookup` also resolves symbols of the library's
  dependencies; there is no whitelist, and none would be a security
  isolation.
- Current exclusions are owned by [FFI.md](../../../spec/semantics/FFI.md#exclusions):
  Integer-to-pointer conversion, arbitrary pointer arithmetic, direct C arrays
  by value, packed layouts, bitfields, flexible array members, variadic calls
  outside the explicit `std:ffi` declaration subset,
  `long double`, native callbacks/upcalls and retained callbacks, C-thread guest
  ingress, C++ class ABI, mandatory binding generators, external providers in
  Native Image, unverified platforms, guest-supplied library paths and native
  sandboxing. Host-authorized absolute targets remain valid. Public
  `std:ffi` has no TEXT/BLOB input descriptor; `std:sqlite` supports typed
  TEXT/BLOB parameters through its private library adapter.
- C calls are **synchronous**: they introduce no implicit suspension, and a
  blocked call holds its Actor.
- Session close waits for admitted calls, so a blocked C call can delay it.
- No isolation of the process from arbitrary C behavior is guaranteed.

## Relationship to `std:ffi` and `std:sqlite`

- **`std:ffi`** defines the public Protos API: ordinary
  frozen scalar/layout descriptors, Array-based signatures, typed pointers,
  bounded memory, group arguments/results by value, custody and explicit
  Map/Array/Object projections and snapshots, implemented in Protos over
  these provider operations. See the [public guide](../library/ffi.md).
- **`std:sqlite`** provides the ordinary Protos SQLite library:
  memory and persistent file connections, prepared Integer/Float/TEXT/BLOB/null
  parameters, copied rows, explicit transactions, native busy timeout and
  `Closable` lifecycle. SQLite parses one complete statement, including
  conventional terminators and trailing comments. Application developers should
  start with the [SQLite guide](../library/sqlite.md).

`std:sqlite` is implemented above `std:ffi` and this provider; its borrowed-memory
adaptation is private to `std:sqlite`. It remains separate from public R2
pointers and regions: there is no public private-style `FFI.borrowed` or
`FFI.copy` operation. Ordinary FFI snapshots do not change the SQLite adapter.

| | FFM provider | `std:ffi` | `std:sqlite` |
|---|---|---|---|
| Owner of | external FFM provider, bounded generic ABI, I085 integration | public `std:ffi` in Protos | idiomatic SQLite library |
| Declarations | provider-private `signature`/`param`/`bind` | `FFI.bind`, public descriptors, Array signatures | hidden behind the library |
| Results with `out` | provider-private indexed value | final public Arrays | library values |
| Resources | owned/borrowed custody, `release`, session/Actor control | public owned/out/release abstractions | connections, statements, `Closable` |
| SQL | raw C calls, synchronous | — | one complete statement with conventional terminators, typed parameters including TEXT/BLOB, copied rows, persistent files and explicit transactions |

## Limits

Linux x86-64 LP64 only: portable JVM with the external provider, or installed
Native Image with the same backend integrated. Verified structs/unions by value
are supported; Native Image additionally requires the exact physical signature
to be registered. Neither profile provides native callbacks/upcalls, variadic
calls outside explicit `std:ffi` variadic declarations, C++ class ABI or a
native sandbox. Public `std:ffi` has no
TEXT/BLOB input binding with `SQLITE_TRANSIENT`; `std:sqlite` supplies typed
TEXT/BLOB binding through its private adapter, without additional public FFI
API or SQLite-specific Java infrastructure.
