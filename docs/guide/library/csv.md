# CSV

`std:csv/csv` reads and writes comma-separated values whose fields are
Strings. It implements quoting, embedded separators and line breaks so that
programs never split CSV text by hand. It does not interpret numbers, dates or
headers: those meanings belong to your application. This guide is
non-normative; see [`protos/lib/csv/csv/module.protos`](../../../protos/lib/csv/csv/module.protos).

```protos
CSV: import("std:csv/csv")
```

## A minimal example

```protos
CSV: import("std:csv/csv")

rows: CSV.parse("name,qty\r\n\"Pens, blue\",12\r\n")
rows[1][0]                      // "Pens, blue"
CSV.encode([["a", "b,c"]])      // "a,\"b,c\"\r\n"
```

## The data model

A document is an Array of rows; each row is an Array of Strings.

- Fields are separated by commas.
- A field may be quoted with `"`; a quote inside it is doubled (`""`).
- Quoted fields may contain commas, quotes, CR and LF.
- Rows end with CR, LF or CRLF when parsing.
- An empty field is the empty String `""`.

## Operations

| Operation | Result |
|---|---|
| `CSV.parse(text)` | Array of rows of Strings |
| `CSV.encode(rows)` | CSV text; quotes only fields containing a comma, quote, CR or LF, and ends every row with CRLF |
| `CSV.rowParser(emit)` | Incremental parser with `feed(text)` and `finish()` |
| `CSV.readRows(textReader, emit)` | Borrowing adapter with `read()` answering a Future |
| `CSV.writeRows(textWriter)` | Borrowing adapter with `feed(row)` and `finish()` answering Futures |

`encode` rejects an empty row (a row with no fields), because it has no CSV
representation.

## Incremental parsing

`rowParser(emit)` calls `emit(row)` once per **completed** row. Chunk
boundaries may fall anywhere — inside a quoted field or between CR and LF —
without changing the result. `finish()` ends the input and completes a final
row that lacks a terminator.

Malformed input (for example an unterminated quoted field), a failing `emit`,
or any use after `finish()` signals an Error and leaves the parser terminal.

## Text I/O composition

`readRows(textReader, emit)` answers an adapter whose `read()` reads one chunk,
feeds it to a row parser and answers a Future of `true`, or of `false` once the
input ended and the parser finished. Only one read may be pending.

`writeRows(textWriter)` answers an adapter whose `feed(row)` encodes and writes
one row, and whose `finish()` is an ordered zero-output barrier. Both answer a
Future of the adapter.

Neither adapter flushes, closes or takes ownership of its reader or writer:
they are **borrowed** for the adapter's use, and the caller remains responsible
for their lifetime. See the [I/O guide](io.md).

## A tabular example

```protos
Arrays: import("std:collections/array")

rows: CSV.parse("product,qty\r\nPen,12\r\nInk,3\r\n")
records: Arrays.drop(rows, 1)
names: Arrays.map(records, (record) => { record[0] })
CSV.encode(Array(Array("products"), Array(Arrays.reduce(names, (a, b) => { a + ";" + b }))))
```

Converting `"12"` into a number is an explicit application step; the cookbook
example shows one.

## Learn more

- Tutorial: [`15-structured-data/04-csv-rows.protos`](../../../protos/tutorials/15-structured-data/04-csv-rows.protos).
- Cookbook: [`examples/data/csv-summary.protos`](../../../protos/examples/data/csv-summary.protos).
- Tests: [`protos/tests/library/csv/`](../../../protos/tests/library/csv/).
