# std:html workloads

`Workloads.protos` provides deterministic, locally authored workloads for the
ordinary Protos `std:html` implementation. It is not part of the conformance
corpus or of the integrated test suite, and it does not self-time.

Each workload family has three separate phases:

- `prepare(family, size)` builds the fixture: input Strings, Maps, URI
  occurrences or previously constructed node trees. It is outside every
  measured interval and rejects a size outside `0..maximum(family)`.
- `run(family, fixture)` performs only the measured operation: construction,
  public escaping or rendering. Several constructed results are kept in
  exact-length Arrays.
- `verify(family, size, result)` compares the result with expectations
  composed without any `std:html` constructor, renderer or escaping operation.
  A measurement is valid only when it answers `true`.

`series(family, first, levels, consume)` hands `consume` one untimed record
`{ family; size; fixture }` per level, doubling the size from `first`, and stops
before the size exceeds `maximum(family)`.

| Family | Measured operation | Verification | Maximum size |
|---|---|---|---:|
| `construct-small` | `size` `p` elements with a class, text, `em` and a URI `a` | every element name, attribute, text, `em` and `a` child | 1048576 |
| `construct-wide` | one `ul` with `size` distinct String children | element name and every child value | 1048576 |
| `construct-attributes` | one `div` admitting `size` reverse-ordered `data-*` attributes | element name, every attribute name and value, no children | 1048576 |
| `construct-uris` | an `a` and an `img` for each of `size` references cycling through five fixed URIs | `2 * size` elements with the exact admitted spelling, `a` content and empty `img` children | 1048576 |
| `construct-metadata` | four social `meta` elements, one `og:image:width` of `size + 1` digits | exact child order, selectors, content and dimension spelling | 1048576 |
| `escape-text-plain` | `escapeText` with no replacement | exact String | 1048576 |
| `escape-attribute-replacements` | `escapeAttribute` with quotes, `&` and tags | exact String | 1048576 |
| `escape-unicode` | `escapeText` of 2-, 3- and 4-octet scalars, combining marks, U+FEFF and `<` | exact String | 1048576 |
| `escape-dense` | `escapeAttribute` where every character is replaced | exact String | 1048576 |
| `render-wide` | rendering a prebuilt `ul` of `size` distinct `li` nodes | exact markup | 65536 |
| `render-deep` | rendering `size` nested `div` elements | exact markup | 128 |
| `render-shared` | rendering one shared `b` node appearing `size` times | `size` occurrences of `<b>s</b>` | 65536 |
| `render-ordered-attributes` | rendering `size` attributes inserted in ASCII order | exact markup | 65536 |
| `render-reversed-attributes` | rendering `size` attributes inserted in reverse order | exact markup | 65536 |
| `render-large-text` | rendering a large unchanged ASCII text child | exact markup | 131072 |
| `render-mixed-text` | rendering a large text child with sparse replacements | exact markup | 131072 |
| `document` | constructing and rendering a representative document of `size` sections | the complete independently composed document | 4096 |
| `limit-rejection` | rendering `size` `<` characters under `maxOutputBytes` 1024 | `true` exactly when `4 * size + 7 > 1024`; only `HtmlLimitError` counts as rejection, every other Error propagates | 1048576 |

The representative document is built locally from headings, paragraphs,
links, lists, a table, code blocks in `pre` and social metadata, and
reproduces no website implementation or content. Its oracle,
`expectedDocument(size)`, is literal expected markup with each section's
decimal index inserted: ASCII-ordered attributes, void `meta` and `link` tags,
escaped `&`, `<` and `>`, literal quotes in text, the exact code-block
newlines, and no `pre` compensation because the `pre` content begins with
`code` markup.

Sizes double linearly in the measured dimension: URI admissions,
distinct wide-tree nodes and shared-subtree occurrences all grow in proportion
to `size`. Rendered families stay within the default `std:html` limits; the
limits themselves are never altered.

An external authorized runner owns everything that is measured: cold process
startup, first invocation, warm-up, repetitions and steady-state samples, JVM
versus Native configuration, allocation and GC observations, the exact Protos
revision, and output byte counts and digests. Startup, first-invocation and
steady-state results are reported separately; a first invocation inside an
already running process is not equivalent to a cold process start.

No measurement has been executed for these workloads and no speedup is
claimed.
