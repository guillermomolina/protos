# Standard Library structured HTML generation

Language version: 0.1
Status: Draft
Decision: D267-C1-R1, D273-C2-R1

This document is the primary normative owner of `std:html`, an independently
importable, authority-free ordinary Standard Library MODULE. It introduces no
grammar construct, Core type, Prelude binding, runtime family, value family or
ambient authority. The ordinary module, invocation, object, collection,
matching, encoding and Error rules continue to apply under their own owners.

## 1. Scope and non-goals

`std:html` is structured HTML **generation**. It is not an HTML parser, not a
sanitizer of arbitrary HTML, and not a template language.

- The admitted element and attribute vocabulary (§6) is intentionally bounded.
  Every name outside it is rejected; there is no unsafe alternative,
  permissive mode or raw-HTML bypass.
- Serialization does not validate every browser content model and does not
  claim complete HTML document validation.
- URI admission (§7) is distinct from attribute escaping (§5). An admitted URI
  is not an authenticated destination, and admission authorizes no fetching,
  network, DNS, HTTP or filesystem access.
- Consumer-specific link and content policies remain external. Permission to
  generate `a` and `img` elements is not permission to project arbitrary
  untrusted Markdown or arbitrary untrusted node trees without such a policy.
- The security contract concerns untrusted **data** (Strings and attribute
  values). It is not a sandbox against a malicious Protos program that
  redefines ordinary behavior.
- Markdown (`MARKDOWN.md`) and XML (`XML.md`) retain their independent
  normative owners. This document adds no HTML projection API to Markdown.

## 2. Public exports

```protos
Html: import("std:html")
```

The public own exports are exactly:

- `element(name, ...items)`
- `fragment(...children)`
- `doctype()`
- `escapeText(text)`
- `escapeAttribute(text)`
- `render(root, limits: %{})`
- `HtmlLimitError`
- one variadic tag-specific constructor for each admitted element name of §6.1:

```text
html head body title meta link
header footer main nav section article aside
div span p
h1 h2 h3 h4 h5 h6
a img
strong em b i del s small mark
code pre blockquote
ul ol li dl dt dd
table caption thead tbody tfoot tr th td
br hr wbr
figure figcaption details summary
input label
```

A tag-specific constructor `Html.t(...items)` has exactly the behavior of
`Html.element("t", ...items)`. No internal helper, policy table or SOURCE
component is exported. `HtmlLimitError` is an ordinary Error prototype whose
immediate parent is `Error` (`ERRORS.md`).

Every export except `HtmlLimitError` is an ordinary callable Closure with
ordinary invocation semantics, including default arguments, named arguments
and positional rest. `HtmlLimitError` is an ordinary exported Error prototype,
not a callable operation of this module. An extracted
constructor (`div: Html.div`) behaves identically; there is no receiver
rebinding, implicit construction context or caller-context modification.

```protos
Html: import("std:html")
div: Html.div
h1: Html.h1
p: Html.p

document: div(
    %{"class": "content"},
    h1("Protos"),
    p("A prototype-based programming language")
)
Html.render(document)
// <div class="content"><h1>Protos</h1><p>A prototype-based programming language</p></div>
```

## 3. Structured node representation

Text is represented directly by ordinary Strings. The only other node kinds are
ordinary objects with exactly these local slots:

```protos
{ kind: "element"; name: "div"; attributes: %{}; children: [] }
{ kind: "fragment"; children: [] }
{ kind: "doctype" }
```

`name` is an admitted element name, `attributes` is a normal standard Map and
`children` is an Array. No other node kind exists. There is no authenticity
registry or privileged representation: independently constructed ordinary data
with exactly this shape is accepted when it passes the validation of §9.

No Integer, Float, Boolean, `null`, foreign value, Closure, Map, Array or other
object is coerced into textual content. A Closure supplied as content is never
invoked.

## 4. Construction

`element(name, ...items)` requires an admitted element name (§6.1). When the
first item is a normal standard Map (recognized by the ordinary empty matcher
Map, `MATCHING.md`) it supplies the attributes; otherwise every item is a
child. A Map in any later position is not an attribute bag and is rejected as
a child. `fragment(...children)` treats every argument as a child.
`doctype()` takes no argument.

Constructors:

- validate the element name, the attribute entries and values (§6, §7), and
  the immediate admissibility of every child: a String or a value with an
  admitted node shape; void elements admit no child; `title` admits only String
  children; `doctype` is admitted only as the first child of a fragment;
- return a fresh node with a fresh attribute Map, which snapshots the entries of
  the caller-supplied Map, and a fresh child Array that preserves the exact child
  order and retains each child object by identity;
- freeze the fresh node and its freshly created containers;
- never mutate, freeze or copy caller-owned objects and never copy complete
  existing subtrees: children are stored by identity.

Core `freeze()` is shallow. Caller-supplied descendants do not become deeply
immutable; they are validated again whenever they are rendered.

## 5. Escaping

`escapeText(text)` and `escapeAttribute(text)` require a String and answer an
ordinary String; no separate allocation or identity guarantee is made. Both use the same escaping kernel used by `render`.

| Input | Text context | Attribute context |
| --- | --- | --- |
| `&` | `&amp;` | `&amp;` |
| `<` | `&lt;` | `&lt;` |
| `>` | `&gt;` | `&gt;` |
| U+000D | `&#13;` | `&#13;` |
| `"` | unchanged | `&quot;` |
| `'` | unchanged | `&#39;` |
| U+0000 | ordinary `Error` | ordinary `Error` |

Every other Unicode scalar, including supplementary scalars, combining
sequences and U+FEFF at any position including the beginning, is preserved
without normalization. Entity-looking input is ordinary text: `&amp;` becomes
`&amp;amp;`. There is no entity decoding, trusted String or raw escape hatch.
Attribute values are always emitted double-quoted.

## 6. Admitted vocabulary

All element and attribute names are lowercase ASCII and are compared exactly;
uppercase or mixed-case names are rejected, not normalized.

### 6.1 Elements

The admitted elements are exactly the names listed in §2. Every other name is
rejected, including `script`, `style`, `iframe`, `object`, `embed`, `base`,
`template`, SVG and MathML elements. The void elements are exactly
`br hr img input link meta wbr`.

### 6.2 String attributes

Every admitted element admits the global String attributes
`id class title lang dir role` and every name consisting of `data-` or `aria-`
followed by one or more characters of `abcdefghijklmnopqrstuvwxyz0123456789-`.
Element-specific String attributes:

| Element | Attributes |
| --- | --- |
| `meta` | `charset`, `name`, `property`, `content` |
| `link` | `rel`, `type`, `media` |
| `a` | `rel`, `hreflang`, `type` |
| `img` | `alt`, `width`, `height`, `loading` |
| `ol` | `start`, `type` |
| `li` | `value` |
| `th` | `colspan`, `rowspan`, `scope`, `headers`, `align` |
| `td` | `colspan`, `rowspan`, `headers`, `align` |
| `label` | `for` |
| `input` | `type` |

Values must be Strings. Additional exact restrictions:

- `meta` is constrained by §6.2.1.
- `link.rel` is only `"stylesheet"`, `"canonical"` or `"alternate"`.
- `input` is admitted only with `type` `"checkbox"` and `disabled` canonical
  `true`.
- `align` is only `"left"`, `"center"` or `"right"`.

No other microsyntax restriction applies to admitted String values.

#### 6.2.1 Metadata

Apart from global attributes, a `meta` element carries exactly one of these
three forms; every other combination of `charset`, `name`, `property` and
`content` is rejected, including a missing selector, missing `content`, both
selectors, or `charset` together with any of the other three:

1. `charset` alone, whose value is only `"utf-8"`;
2. `name` and `content`;
3. `property` and `content`.

Presence is decided by the attribute entry, not by its value. Every selector,
`charset` and `content` value is a String; no coercion, trimming or case
normalization occurs. Selector, enumeration and dimension matching is exact
and case-sensitive.

`meta.name` is only one of the following; `content` is admitted as stated:

| `name` | `content` |
| --- | --- |
| `description`, `author`, `viewport`, `robots`, `keywords`, `theme-color` | any String |
| `twitter:title`, `twitter:description`, `twitter:image:alt` | any String |
| `twitter:card` | exactly `summary` or `summary_large_image` |
| `twitter:image` | an absolute HTTPS reference admitted by §7.1 |

`meta.property` is only one of the following Open Graph properties:

| `property` | `content` |
| --- | --- |
| `og:title`, `og:description`, `og:site_name`, `og:image:alt` | any String |
| `og:type` | exactly `website` or `article` |
| `og:url`, `og:image` | an absolute HTTP or HTTPS reference admitted by §7.1 |
| `og:image:width`, `og:image:height` | a canonical positive decimal String |

A canonical positive decimal String matches `[1-9][0-9]*` over the ASCII
digits only. It remains a String: it is never converted to a number and no
upper bound applies beyond the resource limits of §10.

Open Graph properties are not admitted as `name`, Twitter names are not
admitted as `property`, and no other selector is admitted, in particular no
other Open Graph or Twitter field, prefix or extension (for example `og:video`,
`og:audio`, `twitter:player`, `twitter:app:name:iphone`) and no general RDFa
`property`. `property` is admitted on no other element.

Metadata `content` is serialized as an ordinary double-quoted attribute value
(§5, §8). Admission is per element: metadata completeness, document-wide
uniqueness, grouping of image properties and placement within `head` are not
validated, and metadata is never generated, deduplicated, grouped or
reordered.

### 6.3 Boolean attributes

| Element | Attribute |
| --- | --- |
| every admitted element | `hidden` |
| `details` | `open` |
| `ol` | `reversed` |
| `input` | `checked`, `disabled` |

Only canonical `true` and `false` are admitted; `"true"`, `"false"`, `null` and
every other value are rejected. `true` emits the bare attribute name; `false`
omits the attribute.

### 6.4 URI attributes

`a.href`, `link.href`, `img.src`, `blockquote.cite` and `del.cite` require a
String admitted by §7.

### 6.5 Rejection

Every attribute not admitted above is rejected, in particular event-handler
attributes, `style`, `srcdoc`, `srcset`, `http-equiv`, `action`, `formaction`
and `target`.

### 6.6 Special contexts

- Void elements admit no children, including empty Strings, and emit only
  their opening tag without a self-closing slash.
- `title` admits only String children.
- `doctype` is admitted only as the root or as the first direct child of a root
  fragment; never within an element or a nested fragment.
- When the serialized content of a `pre` element begins with U+000A, one
  additional U+000A is emitted immediately after the opening tag. This is
  decided from the actual serialized content, including empty leading Strings
  and fragments.

## 7. URI admission

URI admission reuses the RFC 3986 parser of `std:uri`; it is not a general
WHATWG URL parser and never resolves, normalizes, case-folds or rewrites its
input. An admitted value is emitted with its exact original spelling, escaped
as an attribute value (§5).

The input must be a nonempty ASCII String of at most 2048 characters that is
an RFC 3986 URI-reference. It is rejected when it contains a literal space, an
ASCII control character, a backslash, a malformed percent encoding, a
percent-encoded control octet (`%00`–`%1F`, `%7F`), or when it begins with
`//`.

An absolute reference has scheme `http` or `https`, compared with ASCII case
insensitivity, and requires an authority with a nonempty host and no user
information. The host consists of conventional ASCII DNS labels
(`A–Z a–z 0–9 -`, separated by `.`): empty labels, labels with a leading or
trailing hyphen, percent-encoded hosts, IP literals, IDN labels (`xn--` in any
case) and a final label interpretable as a number (a nonempty sequence of ASCII
decimal digits, or `0x` or `0X` followed by zero or more ASCII hexadecimal
digits, so `0x` alone is numeric) are rejected. A port is absent or decimal with
value 1 through 65535.

A relative reference is admitted when it is path-absolute, an ordinary
relative path, a literal `./` or `../` path, query-only or fragment-only.
Relative references remain admitted in every URI attribute of §6.4.

In the parsed path component the percent encodings `%2e`, `%2f`, `%5c` and
`%25`, compared with case-insensitive hexadecimal digits, are rejected.

Admitted examples: `https://protoslang.com/docs`, `http://example.com/page`,
`/docs/guide`, `guide.html`, `./guide.html`, `../guide.html`, `?page=2`,
`#installation`, `docs/file%20name.html`.

Rejected examples: the empty String, `//example.com`, `javascript:example`,
`data:example`, `file:example`, `mailto:example`, `https:example.com`,
`https://user@example.com`, `https://example.com/%ZZ`, `%2e%2e/docs`,
`/docs%2fother`, `/docs%5cother`.

### 7.1 Social metadata URL contexts

The social metadata URL contexts of §6.2.1 apply the complete admission policy
above, through the same single parse of the input, with exactly these
additional requirements:

- `og:url` and `og:image` content must be an absolute reference with scheme
  `http` or `https`;
- `twitter:image` content must be an absolute reference with scheme `https`.

Scheme comparison remains ASCII case-insensitive, an authority with an admitted
host remains required, and the 2048-character maximum and every rejection rule
above remain in force. Every relative reference is rejected in these contexts.
No other restriction applies, and the admitted value keeps its exact original
spelling. Admission performs no network, DNS, HTTP or filesystem access, does
not resolve the reference, does not authenticate its destination, and makes no
server-side request-forgery claim.

## 8. Serialization

`render(root, limits: %{})` validates `limits` completely (§10), then
serializes `root` with a fresh per-invocation state and answers a complete
ordinary String, with no separate allocation or identity guarantee. When
`limits` is omitted it is semantically an empty normal standard Map, so every
default applies; how an implementation represents that default introduces no
Core default-expression rule and exposes no additional public object. There is no module-global rendering state.

- A String emits its escaped text.
- A fragment emits its ordered children with no containing markup.
- An element emits `<name`, its attributes ordered by ASCII name, `>`, its
  children in order, and `</name>`; a void element emits only its opening
  tag.
- A String attribute emits ` name="value"` with attribute escaping; a `true`
  Boolean attribute emits ` name`.
- A doctype emits exactly `<!DOCTYPE html>`.

No whitespace is added except the `pre` compensation of §6.6. Rendering runs
no Task, Future, Actor or hidden I/O and never mutates its input.

## 9. Structural validation

Every reachable value is validated before it is interpreted, using ordinary
reflection: its slot shape (§3), element name, attribute Map entries and values
(§6, §7) and context (§6.6). Traversal is iterative and does not depend on host
recursion. Direct and indirect cycles are detected on the active traversal path
and signal an ordinary `Error`. Acyclic shared subtrees (DAGs) are admitted and
every occurrence is serialized and counted independently; nodes are never
globally deduplicated.

## 10. Resource limits

`limits` must be a normal standard Map. Its keys are a subset of:

| Field | Default | Minimum | Maximum |
| --- | ---: | ---: | ---: |
| `maxOutputBytes` | 8388608 | 0 | 8388608 |
| `maxDepth` | 128 | 0 | 128 |
| `maxNodes` | 262144 | 1 | 262144 |
| `maxWork` | 33554432 | 1 | 33554432 |

Omitted fields take their default. Unknown keys, non-Integer values, explicit
`null` and values outside the inclusive range signal an ordinary `Error` before
serialization starts; there is no implicit conversion. All limits are
inclusive.

- **Depth**: the root has depth 0 and each parent-child edge adds 1; fragments
  participate.
- **Nodes**: every element, fragment, doctype and String occurrence, including
  empty Strings, counts one; attributes are not nodes; shared subtrees count
  once per occurrence.
- **Output bytes**: the UTF-8 octets of the returned String.
- **Work**: the mathematical sum of one unit per node occurrence, per attribute
  entry (including `false` Boolean attributes), per Unicode scalar of each
  element name, attribute name, String attribute value and textual child, and
  per emitted UTF-8 octet. Nothing else is charged: no sorting, frames,
  buffers, time or runtime counters.

For example `Html.render(Html.div("x"))` answers `<div>x</div>`: 2 nodes, 3
element-name scalars, 1 text scalar and 12 output octets total 18 work units.

Contributions are charged and output capacity is checked before the
corresponding output is materialized. Exceeding any limit signals a fresh
occurrence of `HtmlLimitError`.

## 11. Failure

Invalid arguments, structure, vocabulary, attribute values, URIs, contexts,
cycles, U+0000 and limit configurations signal an ordinary `Error`. Resource
excess signals a fresh `HtmlLimitError`. A failed render produces no partial
output, and no failure mutates caller-owned objects.
