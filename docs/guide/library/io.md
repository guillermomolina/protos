# I/O helpers: files, Process streams and buffering

The Standard Library adds four small modules on top of the Core I/O
capabilities. They never create authority: every operation works on a
Filesystem, Process or byte endpoint that your program already holds. The
semantic contracts (ordering, commitment, lifecycle, borrowing versus owning)
are explained in the [Process I/O and authority chapter](../11-process-io-filesystems-and-authority.md)
and owned by [`IO_CORE.md`](../../../spec/io/IO_CORE.md),
[`TEXT_IO.md`](../../../spec/io/TEXT_IO.md),
[`FILESYSTEM.md`](../../../spec/io/FILESYSTEM.md) and
[`PROCESS_IO.md`](../../../spec/io/PROCESS_IO.md). This guide is a practical
summary and is non-normative.

There is no universal Stream object: bytes flow through byte endpoints, text
flows through explicit TextReader/TextWriter layers, and each layer is created
explicitly.

## Whole-file helpers: `std:io/files`

```protos
Files: import("std:io/files")
```

| Operation | Future of |
|---|---|
| `Files.readAllBytes(filesystem, path)` | fresh Bytes with the complete contents |
| `Files.writeAllBytes(filesystem, path, bytes)` | `filesystem`; creates or truncates, writing a snapshot of `bytes` |
| `Files.readAllText(filesystem, path, encoding)` | the contents decoded after the whole file was read |
| `Files.writeAllText(filesystem, path, text, encoding)` | `filesystem` |

- **Authority is explicit.** `filesystem` is a granted Filesystem capability
  (for example from `--allow-filesystem=<dir>`); `path` is resolved inside it.
- **Encodings are explicit.** Pass `Encoding.UTF8` or another Encoding; nothing
  is guessed.
- **Encoding happens first.** `writeAllText` encodes synchronously and signals
  an encoding failure before any filesystem effect.
- **Cleanup is owned by the helper.** Each operation opens and always closes its
  file; a failed write is not retried.
- **Observe the Future.** Call `.value()` before depending on the result.

```protos
path: Path.relative().child("notes.txt")
Files.writeAllText(filesystem, path, "hello", Encoding.UTF8).value()
Files.readAllText(filesystem, path, Encoding.UTF8).value()   // "hello"
```

See [`12-system-resources/02-filesystem-text-roundtrip.protos`](../../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos)
and [`examples/filesystem/cli-confined-data.protos`](../../../protos/examples/filesystem/cli-confined-data.protos).

## Process text streams: `std:io/process_streams`

```protos
ProcessStreams: import("std:io/process_streams")
```

| Operation | Result |
|---|---|
| `ProcessStreams.stdinReader(process)` | fresh **borrowing** TextReader over `process.stdin()` with `process.stdinEncoding()` |
| `ProcessStreams.stdoutWriter(process)` | fresh borrowing TextWriter over `process.stdout()` with `process.stdoutEncoding()` |
| `ProcessStreams.stderrWriter(process)` | fresh borrowing TextWriter over `process.stderr()` with `process.stderrEncoding()` |

The wrappers use the Process's associated encodings and borrow its streams:
closing a wrapper closes only the wrapper, so later Process output remains
available. Writes answer Futures; observe them to keep ordering and to see
failures.

```protos
out: ProcessStreams.stdoutWriter(process)
out.writeLine("ready").value()
out.close().value()
```

This is how authority-dependent learning material in this repository reports
results without the CLI-only `print` convenience; see
[`12-system-resources/01-process-stream-output.protos`](../../../protos/tutorials/12-system-resources/01-process-stream-output.protos).

## Buffered bytes: `std:io/buffered_reader` and `std:io/buffered_writer`

```protos
BufferedReader: import("std:io/buffered_reader").BufferedReader
BufferedWriter: import("std:io/buffered_writer").BufferedWriter
```

Each module publishes one canonical frozen factory provided by the runtime:

- `BufferedReader(source)` borrows a ByteReadable source and may read ahead.
  `BufferedReader.owning(source)` also closes the source when the wrapper is
  closed.
- `BufferedWriter(target)` borrows a ByteWritable target. A successful
  `write()` may only mean the bytes were copied into the wrapper's buffer;
  `flush()` propagates them to the target. `BufferedWriter.owning(target)` owns
  the target.

Ownership is fixed at construction and never enlarges authority. Invalid
underlying arguments fail synchronously before any wrapper or I/O exists.
Close the outermost layer you own, and flush a writer before relying on the
data having reached its target. Successful writes or flushes do not imply
durability; file durability is `sync()` on the File.

## Composing layers

A typical text pipeline chains explicit layers, each with a clear owner:

```text
granted File (byte endpoint)
  -> BufferedReader / BufferedWriter (optional byte buffering)
     -> TextReader(source, encoding) / TextWriter(target, encoding)
        -> std:json/json, std:csv/csv or std:xml/xml adapters (borrowing)
```

The structured-data adapters ([JSON](json.md), [CSV](csv.md),
[XML](xml.md)) borrow the text layer and never close it; your program closes
what it opened, typically in `ensure`.

## Learn more

- [Process I/O, filesystems and authority](../11-process-io-filesystems-and-authority.md)
- [Command line authority flags](../tools/cli.md)
