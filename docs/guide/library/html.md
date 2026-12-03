# Structured HTML

`std:html` builds HTML as ordinary Protos data and renders it to a compact,
escaped String. The normative owner is
[HTML.md](../../../spec/semantics/HTML.md); this guide is non-normative.

It is a generator, not a parser or a sanitizer: it never accepts raw HTML, its
element and attribute vocabulary is deliberately small, and it does not check
every browser content model. Importing it grants no authority.

## Building nodes

Every admitted element has a variadic constructor. An optional normal standard
Map in the **first** position supplies attributes; everything else is a child.
Children are Strings (always text) or other nodes.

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

Map keys are ordinary expressions, so attribute names are written as String
keys (`%{"class": "content"}`); entries on one line are separated by `;`.

Extracted constructors such as `div: Html.div` are ordinary Closures. The
generic form `Html.element("div", ...)` behaves the same way. There is no
template language and no implicit construction context.

## Components, collections and spread

Components are ordinary Closures; collections become children through ordinary
Array transformations and argument spread:

```protos
Arrays: import("std:collections/array")

card: (title, ...body) => {
    Html.section(%{"class": "card"}, Html.h2(title), ...body)
}

names: Array("Ada", "Grace", "Barbara")
list: Html.ul(...Arrays.map(names, (name) => Html.li(name)))

Html.render(card("People", list))
```

`Html.fragment(...children)` groups children without emitting markup. A
complete document starts with `Html.doctype()`, which is admitted only as the
root or as the first child of the root fragment:

```protos
Html.render(Html.fragment(
    Html.doctype(),
    Html.html(%{"lang": "en"},
        Html.head(Html.meta(%{"charset": "utf-8"}), Html.title("Hello")),
        Html.body(Html.p("Hi")))
))
// <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Hello</title></head><body><p>Hi</p></body></html>
```

## Data, not markup

Nodes are fresh frozen ordinary objects (`kind`, `name`, `attributes`,
`children`); the input Maps and Arrays you pass are copied into fresh
containers and never mutated or frozen. Freezing is shallow: a node you built
yourself keeps its own state, and every render validates the whole reachable
structure again. Independently built data with exactly the node shape is
accepted; shared subtrees are fine, cycles are rejected.

No value is converted to text implicitly: Integers, Booleans, `null`, Maps,
Arrays and Closures are rejected as children, and a Closure is never called.

## Escaping

Text and attribute values are always escaped by one shared kernel:

```protos
Html.escapeText("a < b & c")         // a &lt; b &amp; c
Html.escapeAttribute("say \"hi\"")   // say &quot;hi&quot;
Html.render(Html.p("&amp;"))         // <p>&amp;amp;</p>
```

Text escapes `& < >` and carriage return (`&#13;`); attributes additionally
escape `"` and `'` (`&#39;`). U+0000 is an Error. Everything else, including
emoji, combining sequences and U+FEFF, is preserved unchanged.

## Attributes

Global attributes are `id class title lang dir role`, `hidden`, and
`data-*`/`aria-*` names made of lowercase letters, digits and `-`. A few
elements admit more (for example `a` admits `href rel hreflang type`; `td`
admits `colspan rowspan headers align`). Everything else is rejected,
including `style`, every `on*` event handler, `srcset`, `srcdoc`, `target` and
`http-equiv`. Attributes are emitted in ASCII name order.

Boolean attributes take canonical `true` (bare name) or `false` (omitted):

```protos
Html.render(Html.input(%{"type": "checkbox"; "checked": true; "disabled": true}))
// <input checked disabled type="checkbox">
```

The only admitted `input` is a disabled checkbox; `meta`, `link.rel` and
`align` also have small fixed value sets.

## Social metadata

A `meta` element takes exactly one of three forms, plus any global
attributes: `charset` alone (only `"utf-8"`), `name` with `content`, or
`property` with `content`. Open Graph metadata uses `property`; Twitter Cards
use `name`. Every value, including `content`, is a String and is matched
exactly, without trimming or case folding.

| Selector | Content |
| --- | --- |
| `property`: `og:title`, `og:description`, `og:site_name`, `og:image:alt` | any String |
| `property`: `og:type` | `website` or `article` |
| `property`: `og:url`, `og:image` | absolute `http` or `https` URL |
| `property`: `og:image:width`, `og:image:height` | positive decimal String such as `"512"` |
| `name`: `twitter:title`, `twitter:description`, `twitter:image:alt` | any String |
| `name`: `twitter:card` | `summary` or `summary_large_image` |
| `name`: `twitter:image` | absolute `https` URL |

The existing named metadata (`description`, `author`, `viewport`, `robots`,
`keywords`, `theme-color`) keeps accepting any String content. Dimensions are
Strings with no leading zero, sign, space or non-ASCII digit; they are never
converted to numbers. Social URLs pass the same URI admission described below,
and must additionally be absolute: relative references are rejected there.

```protos
Html.meta(%{"property": "og:title"; "content": "Protos"})
Html.meta(%{"property": "og:image:width"; "content": "512"})
Html.meta(%{"name": "twitter:card"; "content": "summary_large_image"})
```

A head composing social metadata with the other metadata operations:

```protos
Html.head(
    Html.meta(%{"charset": "utf-8"}),
    Html.title("Protos"),
    Html.meta(%{"name": "description"; "content": "A prototype-based language."}),
    Html.link(%{"rel": "canonical"; "href": "https://www.protoslang.com/"}),
    Html.meta(%{"property": "og:type"; "content": "website"}),
    Html.meta(%{"property": "og:title"; "content": "Protos"}),
    Html.meta(%{"property": "og:image"; "content": "https://www.protoslang.com/social.png"}),
    Html.meta(%{"name": "twitter:card"; "content": "summary"}),
    Html.meta(%{"name": "twitter:image"; "content": "https://www.protoslang.com/social.png"})
)
// ...<meta content="website" property="og:type">...
```

Content is escaped like every attribute value, and metadata keeps its exact
child order and repeated occurrences. The vocabulary is deliberately closed:
other Open Graph or Twitter fields (`og:video`, `twitter:player`, ...) are
rejected. The library never fetches or authenticates these URLs, does not
generate metadata automatically, and does not promise how any crawler will
interpret it.

## URI admission

`a.href`, `link.href`, `img.src`, `blockquote.cite` and `del.cite` accept only
conservatively admitted URIs: `http`/`https` URLs with a conventional DNS host,
or plain relative references (`/docs`, `guide.html`, `../x`, `?page=2`,
`#top`). `javascript:`, `data:`, protocol-relative `//host`, credentials, IP
literals, encoded path separators and malformed or control percent encodings
are rejected. The admitted spelling is emitted unchanged, then attribute
escaped:

```protos
Html.render(Html.a(%{"href": "/search?q=a&page=2"}, "next"))
// <a href="/search?q=a&amp;page=2">next</a>
```

Admission is a syntactic safety filter, not trust: it does not authenticate the
destination or fetch anything. Whether a link or image may point somewhere is
still your application's policy, and untrusted Markdown or untrusted node trees
need such a policy before they become HTML.

## Limits and failures

`render(root, limits: %{})` enforces inclusive limits; omitted fields use the
defaults, which are also the maximums:

| Field | Default |
| --- | ---: |
| `maxOutputBytes` | 8388608 |
| `maxDepth` | 128 |
| `maxNodes` | 262144 |
| `maxWork` | 33554432 |

```protos
Html.render(Html.div("x"), limits: %{"maxWork": 18})   // <div>x</div>
Html.render(Html.div("x"), limits: %{"maxWork": 17})   // signals HtmlLimitError
```

Logical work counts nodes, attribute entries, name and text scalars and output
bytes, so it is deterministic across runs and runtimes. Exceeding a limit
signals a fresh `Html.HtmlLimitError` (whose parent is `Error`); an invalid
structure, vocabulary, URI or limits Map signals an ordinary `Error`. A failed
render returns nothing at all, never partial HTML.

## Learn more

`std:html` is available on `main` after the 0.4.252 distribution; the social
metadata vocabulary was added after that as well.

- Tutorials: [`16-documents/01-structured-html.protos`](../../../protos/tutorials/16-documents/01-structured-html.protos)
  (text versus markup, attributes, escaping, URI rejection and limits) and
  [`16-documents/05-social-metadata.protos`](../../../protos/tutorials/16-documents/05-social-metadata.protos)
  (Open Graph and Twitter Card metadata and its rejections).
- Cookbook: [`examples/html/document.protos`](../../../protos/examples/html/document.protos)
  (component composition), [`examples/html/social-card.protos`](../../../protos/examples/html/social-card.protos)
  (a reusable page with social metadata),
  [`examples/markdown/article-preview.protos`](../../../protos/examples/markdown/article-preview.protos)
  (Markdown, URI and HTML composition) and
  [`examples/source/highlighted-html.protos`](../../../protos/examples/source/highlighted-html.protos)
  (highlighted code).
