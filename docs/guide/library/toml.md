# TOML

`std:toml/toml` parses TOML documents into **semantic nodes** and encodes node
trees back to TOML text. It is a data library, not a source formatter: comments,
key order spelling, quoting style and layout are not preserved, and encoding
writes a fresh canonical document. This guide is non-normative; see
[`protos/lib/toml/toml/module.protos`](../../../protos/lib/toml/toml/module.protos)
and the [conformance corpus](../../../protos/tests/conformance/library/toml/).

```protos
TOML: import("std:toml/toml")
```

## A minimal example

```protos
TOML: import("std:toml/toml")

config: TOML.parse("name = \"inventory\"\n[server]\nport = 8080\n")
config.kind                                   // "table"
config.value["server"].value["port"].value    // 8080
```

## The data model

`parse` answers the **root table node**. Every node has `kind` and `value`:

| Constructor | `kind` | `value` |
|---|---|---|
| `TOML.string(value)` | `string` | String |
| `TOML.integer(value)` | `integer` | Integer (unbounded) |
| `TOML.float(value)` | `float` | Float |
| `TOML.boolean(value)` | `boolean` | `true` or `false` |
| `TOML.localDate(year, month, day)` | `localDate` | `{ year, month, day }` |
| `TOML.localTime(hour, minute, second, fractionCoefficient, fractionDigits)` | `localTime` | `{ hour, minute, second, fraction }` |
| `TOML.localDateTime(year, month, day, hour, minute, second, fractionCoefficient, fractionDigits)` | `localDateTime` | date and time fields plus `fraction` |
| `TOML.offsetDateTime(year, month, day, hour, minute, second, fractionCoefficient, fractionDigits, offsetMinutes)` | `offsetDateTime` | as above plus `offsetMinutes` |
| `TOML.array(...nodes)` | `array` | Array of nodes; elements may have different kinds |
| `TOML.table(name, node, ...)` | `table` | Map from key to node, built from alternating names and nodes |

A `fraction` is `{ coefficient, digits }`: `TOML.localTime(23, 59, 58, 1234, 4)`
is `23:59:58.1234`. Temporal constructors validate the proleptic Gregorian
calendar (years 1–9999), hours 0–23, minutes 0–59 and seconds 0–60;
`offsetMinutes` must lie in −1439..1439. Values are not clamped.

`array` and `table` check only each element's immediate envelope (a known
`kind` and a `value`). They do not prove that a hand-built tree is recursively
valid TOML; `encode` performs that full validation.

## Parsing and dialects

- `TOML.parse(text)` parses one complete **TOML 1.1** document.
- `TOML.parseDialect(text, version)` selects `"1.0"` or `"1.1"` explicitly; any
  other version signals an Error.

Both dialects share one parser. TOML 1.0 additionally rejects the `\e` and
`\xHH` string escapes, inline tables that span lines or end with a trailing
comma, and times written without seconds:

```protos
TOML.parse("start = 07:30\n")                 // accepted (TOML 1.1)
TOML.parseDialect("start = 07:30\n", "1.0")   // signals an Error
```

Duplicate keys, keys that conflict with an existing table or value, invalid
dates and times, and other malformed text signal an Error. There is no partial
result.

## Encoding

`TOML.encode(rootTable)` answers TOML document text. A root that is not a table,
or a tree that cannot be validly encoded (for example a malformed hand-built
node deep inside an array), signals an Error. Floats are written as shortest
round-trip tokens.

A realistic configuration round trip, adjusting a parsed tree through the node
model:

```protos
settings: TOML.parseDialect("[database]\npool = 8\n", "1.0")
settings.value["database"].value["pool"] = TOML.integer(16)
settings.value["updated"] = TOML.localDate(2026, 12, 3)
TOML.encode(settings)
```

## Boundaries

- Semantic processing only: no comment or formatting preservation and no
  round-trip source formatter.
- No implicit file access; read the text with the [I/O helpers](io.md).
- Importing the module grants no authority.

## Learn more

- Tutorial: [`15-structured-data/03-toml-configuration.protos`](../../../protos/tutorials/15-structured-data/03-toml-configuration.protos).
- Cookbook: [`examples/data/toml-settings.protos`](../../../protos/examples/data/toml-settings.protos).
