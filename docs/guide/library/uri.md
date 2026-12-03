# URI references

`std:uri` parses, formats and resolves RFC 3986 URI references. It is purely
syntactic: it performs no network access, no DNS lookup and no file access, and
a parsed URI is **not** thereby safe for HTML, HTTP or filesystem use. This
guide is non-normative; see [`protos/lib/uri/module.protos`](../../../protos/lib/uri/module.protos)
and the [URI tests](../../../protos/tests/library/uri/).

```protos
Uri: import("std:uri")
```

## A minimal example

```protos
Uri: import("std:uri")

base: Uri.parse("https://docs.example.com/guide/start.html")
link: Uri.resolve(base, Uri.parse("../api/"))
Uri.format(link)          // "https://docs.example.com/api/"
```

## The record

`Uri.parse(text)` answers a fresh frozen ordinary object with exactly seven
components:

| Component | Example for `https://user@example.com:8080/a/b?x=1#top` |
|---|---|
| `scheme` | `https` |
| `userInfo` | `user` |
| `host` | `example.com` |
| `port` | `"8080"` (a String, spelled as written) |
| `path` | `/a/b` |
| `query` | `x=1` |
| `fragment` | `top` |

- **Absent versus empty.** An absent component is `null`; a present but empty
  one is `""`. `x:path?` has query `""`, while `x:path` has query `null`.
  `path` is always a String (possibly empty).
- **Absolute versus relative.** An absolute URI has a scheme; a relative
  reference (`../api/`, `?page=2`, `#top`, `//host/x`) does not.
- **Authority.** `userInfo`, `host` and `port` belong to the authority; they
  are all `null` when no `//` authority is written.
- **Spelling is preserved.** Accepted text is kept as written: case,
  percent-encodings and leading zeros are not normalized.

Invalid text (for example a space or an invalid percent-encoding) signals an
Error.

## Formatting and resolution

- `Uri.format(reference)` serializes a validated seven-component record.
- `Uri.resolve(base, reference)` applies RFC 3986 §5 reference resolution
  against an **absolute-URI** base: the scheme must be present and the
  fragment must be absent. It answers a fresh frozen record. Dot segments
  are removed as the RFC requires; other spelling is preserved. The
  reference being resolved may contain a fragment. A relative base or a
  base containing a fragment signals an Error.

```protos
base: Uri.parse("https://shop.example.com/catalog/pens/index.html?page=2")
Uri.format(Uri.resolve(base, Uri.parse("blue.html")))   // .../catalog/pens/blue.html
Uri.format(Uri.resolve(base, Uri.parse("?page=3")))     // .../catalog/pens/index.html?page=3
Uri.format(Uri.resolve(base, Uri.parse("#top")))        // ...index.html?page=2#top
```

## Boundaries and other policies

Resolution answers a syntactically valid reference, nothing more. Other
libraries apply their own admission rules on top:

- [`std:html`](html.md#uri-admission) admits only conservative `http`/`https`
  URLs and plain relative references in attributes such as `href`.
- [`std:http/url_client`](http.md) requires its own URL form and an explicit
  Network and Resolver authority to connect.

Never fetch or open a resolved URI merely because it parsed.

## Learn more

- Tutorial: [`15-structured-data/05-uri-references.protos`](../../../protos/tutorials/15-structured-data/05-uri-references.protos).
- Cookbook: [`examples/data/uri-links.protos`](../../../protos/examples/data/uri-links.protos).
