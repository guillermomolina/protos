# Internationalization

Four ordinary Standard Library modules translate application messages with
explicit catalogs and select cardinal plural forms from versioned Unicode CLDR
data. The normative owner is
[INTERNATIONALIZATION.md](../../../../spec/semantics/INTERNATIONALIZATION.md); this
guide is non-normative.

| Module | Public surface |
|---|---|
| `std:i18n/locale` | `normalize(tag)` |
| `std:i18n/catalog` | `Catalog(locale, messages)` |
| `std:i18n/translator` | `Translator(catalogs)`, answering `translate` and `translatePlural` |
| `std:i18n/plural` | `category(locale, count)`, `requiredCategories(locale)`, `dataVersion` |

There is no aggregate `std:i18n` module. The library never reads the operating
system locale, environment variables or any other ambient setting: every
locale is an explicit String supplied by the application. It does not format
numbers, dates or times, and importing it grants no authority.

## Locales

A locale is an ordinary String. `normalize` checks a small language-tag profile
and answers its canonical spelling:

```protos
Locale: import("std:i18n/locale")

Locale.normalize("ES-es")            // "es-ES"
Locale.normalize("zh-hant-tw")       // "zh-Hant-TW"
Locale.normalize("ca-es-VALENCIA")   // "ca-ES-valencia"
Locale.normalize("es-419")           // "es-419"
```

The profile is `language[-Script][-REGION](-variant)*`: a two- or three-letter
language, an optional four-letter script, an optional two-letter or
three-digit region and distinct variants. Input is 2 to 128 ASCII characters
separated by single hyphens. Underscores (`en_US`), extensions
(`en-US-u-nu-arab`), private use (`x-private`), surrounding whitespace and
non-ASCII characters signal an `Error`. Validity is structural: `zz-ZZ` is a
valid tag even though no plural data exists for it.

## Catalogs

A catalog is immutable data for one locale. Messages are a normal Map from
exact message identifiers to either a String template or a Map of cardinal
plural categories to String templates:

```protos
Catalog: import("std:i18n/catalog")

english: Catalog("en", %{
    "menu.file": "File"
    "greeting": "Hello, {name}!"
    "files.selected": %{"one": "{count} file selected"; "other": "{count} files selected"}
})
english.locale                        // "en"
english.messages["menu.file"]         // "File"
```

Identifiers are exact and case-sensitive; dots have no special meaning, so
contextual identifiers such as `"menu.file"` and `"dialog.file"` are just
distinct keys. An empty String is a present translation.

`Catalog` answers a fresh frozen record with exactly the slots `locale` and
`messages`. The messages and every plural Map are fresh frozen copies; your
own Maps stay open and are never retained. Only normal Maps are accepted
(not `IdentityMap`, Arrays or ordinary objects).

A plural message must supply `other` and every category that the locale can
reach for whole numbers (`requiredCategories`); extra known categories are
accepted. Singular-only catalogs never consult plural data, so any valid tag
works for them.

### Building catalogs from ordinary data

External catalogs (a JSON or TOML file your application is already allowed to
read, for example) are converted to the same Map model by the application.
The library defines no file format or loading API. A Translator also accepts
any ordinary record with exactly the two own slots `locale` and `messages`:

```protos
Translator: import("std:i18n/translator")

record: { locale: "pt-BR"; messages: %{"hello": "Olá"} }
Translator([record]).translate("hello")   // "Olá"
```

## Translators and ordered fallback

`Translator(catalogs)` takes an Array of 1 to 64 catalogs and searches them in
order. The **first** catalog that contains the identifier is selected, and its
message is rendered:

```protos
spanish: Catalog("es", %{"greeting": "¡Hola, {name}!"})
translator: Translator([spanish, english])

translator.translate("greeting", arguments: %{"name": "Ana"})   // "¡Hola, Ana!"
translator.translate("menu.file")                               // "File" (from english)
```

The two operations are:

```text
translate(id, arguments: emptyArguments)
translatePlural(id, count, arguments: emptyArguments)
```

A missing identifier signals an `Error`; the identifier itself is never
returned. When the selected message has the wrong kind (singular versus
plural) or a placeholder has no argument, an `Error` is signalled and no later
catalog is consulted.

## Templates and arguments

Templates are deliberately small: `{name}` inserts the argument `name`, `{{`
and `}}` are literal braces, and everything else is copied exactly. Names
start with an ASCII letter or underscore and continue with letters, digits or
underscores (at most 64). There are no expressions, member access, format
specifiers or nested placeholders; malformed templates are rejected when the
catalog is built.

```protos
braces: Catalog("en", %{"set": "{{{item}}} is a set"})
Translator([braces]).translate("set", arguments: %{"item": "x"})   // "{x} is a set"
```

`arguments` is a normal Map from names to Strings. Every entry is checked,
including unused ones, and extra entries are allowed. Values are inserted as
literal text: they are never parsed as templates, converted, escaped or
evaluated.

Translated Strings are **not** safe HTML, safe terminal cells or any other
destination-specific representation. Escape at the destination, for example
with `std:html` text nodes:

```protos
Html: import("std:html")

comment: Catalog("en", %{"said": "{who} said hello"})
text: Translator([comment]).translate("said", arguments: %{"who": "<script>"})
Html.render(Html.p(text))   // "<p>&lt;script&gt; said hello</p>"
```

## Plurals

`translatePlural` picks the variant with the **selected catalog's** locale.
The Integer count chooses grammar only; the displayed number is an ordinary
argument that your application formats itself:

```protos
translator.translatePlural("files.selected", 1, arguments: %{"count": "1"})
// "1 file selected"
translator.translatePlural("files.selected", 1000, arguments: %{"count": "1,000"})
// "1,000 files selected"
```

No `count` argument is injected automatically. When a later catalog in a
different language is selected by fallback, that catalog's language chooses
the category; variants from different catalogs are never mixed.

`std:i18n/plural` exposes the same selection directly:

```protos
Plural: import("std:i18n/plural")

Plural.category("es", 1)              // "one"
Plural.category("es", 1000000)        // "many" ("1 millón de ...")
Plural.category("es", 2000000)        // "many"
Plural.category("pt-BR", 0)           // "one"
Plural.category("pt-PT", 0)           // "other"
Plural.category("pt-AO", 0)           // "other" (European Portuguese data)
Plural.requiredCategories("ru")       // ["one", "few", "many", "other"]
Plural.dataVersion                    // "49"
```

Counts are nonnegative Integers of any size; Floats, Fractions and negative
numbers signal an `Error`. Locales resolve through the CLDR data only: the
exact tag, then explicit CLDR parent locales, then removal of trailing subtags.
There is no root or default fallback, so a language without data (such as
`zz`) signals an `Error`. Decimal and ordinal rules are not provided.

## Limits

| Resource | Maximum |
|---|---:|
| Locale tag | 128 |
| Message identifier | 256 |
| Placeholder or argument name | 64 |
| Catalogs per Translator | 64 |
| Messages per Catalog, and in total per Translator | 65536 |
| Template | 65536 |
| Source scalars per Catalog, and in total per Translator | 8388608 |
| Arguments per translation | 256 |
| Argument name and value scalars per translation | 1048576 |
| Rendered String | 1048576 |

Lengths count Unicode scalars. Exceeding any limit signals an ordinary
`Error`.

## Concurrency

Catalogs are frozen ordinary data and can be sent to another Actor with the
existing transfer rules; build a Translator inside the Actor that uses it.
Translators hold no mutable state, start no Tasks and take no locks.

## Data provenance

Plural rules and parent locales are projected offline from Unicode CLDR 49
(`plurals.xml` and `supplementalData.xml`); see
[THIRD_PARTY_NOTICES.md](../../../../THIRD_PARTY_NOTICES.md) and the
[upstream README](../../../../protos/tests/conformance/library/i18n/upstream/README.md).

See also the [lesson](../../../../protos/tutorials/18-application-libraries/07-internationalization.protos)
and the examples
[localized-messages.protos](../../../../protos/examples/i18n/localized-messages.protos) and
[locale-plurals.protos](../../../../protos/examples/i18n/locale-plurals.protos).
