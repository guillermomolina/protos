# Standard Library portable internationalization

Language version: 0.1
Status: Draft
Decision: D289-C1-R1

This document is the primary normative owner of the ordinary Standard Library
MODULEs `std:i18n/locale`, `std:i18n/catalog`, `std:i18n/translator` and
`std:i18n/plural`. They are independently importable and authority-free. They
introduce no grammar construct, Core type, Prelude binding, runtime family,
value family or ambient authority. The ordinary module, invocation, object,
collection, matching, String, transfer and Error rules continue to apply under
their own owners.

## 1. Scope and authority

The modules provide:

- canonical normalization of a bounded language-tag profile (§3);
- immutable message Catalog data (§4);
- explicit ordered message translation (§5) with a strict named-placeholder
  template grammar (§6); and
- exact cardinal plural category selection for plain nonnegative Integers from
  pinned Unicode CLDR 49 data (§7).

The observable behavior in this document is normative. The internal module
layout, the private representation of compiled templates and indexes, the
offline data generator and the generated source layout are not normative.

These modules preserve, and do not modify:

- strict String composition (D141) and ordinary String literal semantics
  without interpolation (D150);
- exact Unicode scalar identity and scalar indexing (D157);
- Map initial association semantics, including duplicate-key rejection
  (D136);
- ordinary module publication and Actor-local module instances (D242);
- temporal values and canonical serialization (LIB013), and the existing JSON,
  TOML and CSV behavior;
- existing terminal Unicode admission and width behavior; and
- existing Actor and isolated-parallel (P) transfer rules.

## 2. Public module surface

Each module publishes exactly the following own slots; no other public slot
exists. There is no aggregate `std:i18n` module.

| Module | Own public slots |
|---|---|
| `std:i18n/locale` | `normalize` |
| `std:i18n/catalog` | `construct` (invoked as `Catalog(locale, messages)`) |
| `std:i18n/translator` | `construct` (invoked as `Translator(catalogs)`) |
| `std:i18n/plural` | `category`, `requiredCategories`, `dataVersion` |

- `normalize(tag)` answers the canonical String of `tag` (§3).
- `Catalog(locale, messages)` answers a fresh frozen Catalog record (§4).
- `Translator(catalogs)` answers a fresh frozen Translator (§5).
- `category(locale, count)` answers the cardinal category String of `count`
  (§7).
- `requiredCategories(locale)` answers a fresh frozen normal Array of the
  categories reachable for plain nonnegative Integers in `locale`, always
  including `"other"`, in canonical category order (§7).
- `dataVersion` is the String `"49"`. The `std:i18n/plural` module object is
  frozen through ordinary freezing; assigning `dataVersion` or defining a slot
  on it signals `Error`.

Importing `std:i18n/locale`, `std:i18n/catalog` or `std:i18n/translator`
neither loads nor initializes the cardinal plural data. Plural data is
resolved only by an operation that requires it.

## 3. Language-tag profile

A locale is an ordinary semantic String. There is no Locale object family.

The input is validated before normalization. It must satisfy
`String.recognizes`, contain 2 through 128 Unicode scalars inclusive and
consist only of ASCII scalars. It is a sequence of subtags separated by exactly
one hyphen (`-`, U+002D); empty subtags, and therefore leading, trailing and
repeated separators, are invalid. Every subtag consists of ASCII letters and
ASCII digits only.

The subtags are parsed in this order:

1. a mandatory primary language of two or three ASCII letters;
2. an optional script of exactly four ASCII letters;
3. an optional region of exactly two ASCII letters or exactly three ASCII
   digits;
4. zero or more variants, each either five through eight ASCII alphanumerics,
   or exactly four ASCII alphanumerics beginning with a digit.

Every remaining subtag must be a variant. Two variants equal after ASCII case
folding are a duplicate and invalid.

Consequently underscores, surrounding or embedded whitespace, extension
sequences (singleton subtags), private-use sequences, extended-language
subtags and grandfathered forms that do not satisfy this profile are invalid.
Tags are not validated against any registry: structural validity is
independent of plural data availability.

Normalization answers the subtags joined by single hyphens with the language
in lowercase, the script in title case (first letter uppercase, others
lowercase), an alphabetic region in uppercase, a numeric region unchanged and
variants in lowercase in their original order. Case conversion is ASCII only;
no ambient locale, Unicode normalization or host case mapping participates.

An invalid tag signals a fresh ordinary `Error`.

```text
normalize("ES-es")             == "es-ES"
normalize("zh-hant-tw")        == "zh-Hant-TW"
normalize("ca-es-VALENCIA")    == "ca-ES-valencia"
normalize("es-419")            == "es-419"
normalize("en_US")             signals Error
normalize("en-US-u-nu-arab")   signals Error
normalize("x-private")         signals Error
```

## 4. Catalog admission and snapshots

`Catalog(locale, messages)` normalizes `locale` (§3) and then admits
`messages`.

`messages` must be a normal standard Map: the ordinary empty Map matcher
(`%{}.match(messages) === true`) must accept it. `IdentityMap` values, Arrays
and ordinary objects that merely delegate to `Map` are rejected. Associations
are visited in standard Map insertion order. An empty Map is valid.

Each key is a message identifier: a semantic String of 1 through 256 scalars.
Identifiers are exact and case-sensitive; they are not normalized and have no
selector, path or hierarchical meaning.

Each value is exactly one of:

- a **singular message**: a semantic String template (§6); or
- a **plural message**: a normal standard Map whose keys are cardinal category
  names (`"zero"`, `"one"`, `"two"`, `"few"`, `"many"`, `"other"`) and whose
  values are semantic String templates.

No other value is admitted: no nested message trees, executable values,
`null` or coercion. An empty String template is valid and present.

A plural message admits only the six category names, at most six
associations, requires `"other"`, and requires every category answered by
`requiredCategories(locale)`. Any additional known category is admitted even
when it is unreachable for plain Integers (for example decimal-only
variants). Every supplied template is validated. Plural rule data is resolved
only while admitting a plural message, so a catalog without plural messages is
valid for any valid tag, including tags without plural data.

Every template is validated against §6; a malformed template signals `Error`
at construction.

The result is a fresh frozen ordinary record whose parent is `Object` and
whose own slots are exactly:

- `locale`: the canonical locale String; and
- `messages`: a fresh normal Map holding the admitted identifiers in admission
  order, mapped to the admitted template Strings or to fresh normal Maps of the
  admitted plural variants.

The outer Map and every plural Map are individually frozen. The caller's
collections are never frozen, mutated, retained or exposed; later caller
mutation has no effect on the record. No caller-local slot, delegation
behavior or executable value is copied. Compiled templates and other execution
details are not part of the record. The record is ordinary data, not a new
value family.

Admission dispatches ordinary behavior on the caller's Maps (for example
standard traversal). Deliberately overridden caller behavior keeps its ordinary
language effects and control transfers; admission is not a sandbox. Existing
D136 duplicate-key rejection is unchanged, and admission does not reconstruct
associations replaced before admission.

## 5. Translator construction and ordered lookup

`Translator(catalogs)` requires `Array.recognizes(catalogs)` and 1 through 64
elements. The elements are captured with ordinary Array snapshot semantics and
processed in index order.

Each element must be an ordinary compatible record with exactly the two own
data slots `locale` and `messages`, observed with the existing `slotNames`,
`hasSlot` and `slotValue` reflection. Catalog factory provenance is not
required and no authenticity marker exists. The captured `locale` and
`messages` are admitted with exactly the rules of §4. Every catalog occurrence,
including repeated occurrences of the same record, is counted independently
against the aggregate limits (§8).

The result is a fresh frozen ordinary object whose parent is `Object` and
whose own slots are exactly the two Closure-valued behaviors:

```text
translate(id, arguments: emptyArguments)
translatePlural(id, count, arguments: emptyArguments)
```

`emptyArguments` is a private frozen empty normal Map; an explicit `null` is
invalid. The Translator retains only private immutable captured data; it
retains no caller Map or Array and exposes no parsed template, index or
mutable state.

Each translation proceeds in this order:

1. validate the message identifier (§4);
2. for `translatePlural`, validate `count`: `Integer.recognizes(count)` and
   `count >= 0`;
3. validate and capture the complete argument Map (§6);
4. search the captured catalogs in their supplied order and select the first
   catalog containing exactly `id`;
5. if no catalog contains `id`, signal `Error`;
6. if the selected message is plural for `translate`, or singular for
   `translatePlural`, signal `Error`;
7. for `translatePlural`, determine the category of `count` with the selected
   catalog's locale (§7) and select that variant; and
8. render the selected template (§6).

An empty String is present and stops lookup. A wrong-kind message, missing
argument or any other failure never causes another catalog to be searched.
Variants from different catalogs are never mixed, and a later catalog's
variants are never selected with an earlier catalog's language. The message
identifier is never answered as a substitute translation. Errors are never
swallowed or retried.

The Integer `count` selects grammar only. A displayed count is supplied as an
ordinary String argument; no implicit count argument is injected.

Translation introduces no callbacks, Futures, Tasks, Actors, synchronization,
shared mutable state or automatic locale selection.

## 6. Templates, arguments and substitution

A template is a semantic String of at most 65536 scalars with this grammar:

- every scalar other than `{` and `}` is literal and copied unchanged;
- `{{` denotes one literal `{` and `}}` denotes one literal `}`;
- a single `{` begins a named placeholder, which is the name followed by
  exactly one `}`;
- a name begins with an ASCII letter or `_`, continues with ASCII letters,
  ASCII digits or `_`, and has 1 through 64 scalars.

Unmatched single `}`, unterminated placeholders, empty names, nested
placeholders, `.` or member access, whitespace in names, expressions, format
specifiers and any other name scalar are invalid. Backslash and `$` have no
template meaning. Supplementary scalars, combining marks, controls and
non-normalized sequences are preserved exactly.

`arguments` must be a normal standard Map (§4) of at most 256 associations.
Every association, including unused ones, is validated in standard Map
insertion order: the key must be a valid name and the value a semantic String.
The admitted data is captured in a private snapshot. Extra valid arguments are
permitted.

Rendering visits the selected template's placeholders in template order. A
missing argument signals `Error` at the first placeholder that lacks one.
Repeated placeholders insert the same captured String. Substituted values are
opaque literal data: they are never rescanned as templates, converted,
formatted, escaped, evaluated or validated for any destination. The output
length is measured before the result is materialized. The result is the exact
scalar sequence of the literal and substituted fragments; a template with no
placeholder and no escaped brace may answer its original String.

Rendered Strings are not HTML, terminal cells or any other
destination-specific representation; destinations apply their own escaping.

## 7. Cardinal plural data and locale resolution

The data is the cardinal plural rules and the explicit parent locales of
Unicode CLDR 49, pinned to commit `96e54b273d2da4ec6fbad350ba19ff23fa24a588`
(`common/supplemental/plurals.xml` and the main `parentLocales` block of
`common/supplemental/supplementalData.xml`). Upstream identifiers are
admitted in canonical form (§3) with underscores replaced by hyphens. `root`
is not an admitted locale. Root-target parent entries, the non-likely-script
root policy, the collations component, likely-subtag data and language or
territory aliases do not participate.

The rules are specialized to plain nonnegative Integers: the CLDR operands
`n` and `i` equal the count and `v`, `w`, `f`, `t`, `c` and `e` equal zero.

Rule lookup for a valid locale proceeds as follows:

1. normalize and parse the locale (§3) and discard its variants;
2. if the candidate has a direct rule, select it;
3. otherwise, if the candidate has an explicit non-root parent, resolve the
   parent from step 2;
4. otherwise, if the candidate has both script and region and the
   language-region candidate has a direct rule or an explicit non-root parent,
   resolve the language-region candidate from step 2; if that resolution
   finds no rule, continue with step 5;
5. otherwise remove the last remaining subtag (region, then script) and
   resolve again from step 2;
6. when only the language remains without a rule, the rule is unavailable and
   an `Error` is signalled.

There is no root, default or ambient fallback. The parent mapping is used only
for linguistic data resolution; it never participates in message lookup.

```text
pt-BR -> pt          pt-PT -> pt-PT         pt-AO -> pt-PT
pt-Latn-PT -> pt-PT  pt-Latn-AO -> pt-PT    kok-Latn-IN -> kok-Latn
hi-Latn -> en        zh-Hant-MO -> zh       zz-ZZ -> Error
```

`category(locale, count)` validates the locale (§3), then the count
(`Integer.recognizes(count)` and `count >= 0`), then resolves the rule. Counts
of any magnitude are exact; no Float conversion, saturation or host-width
narrowing occurs. The selected rule's explicit categories are evaluated in
CLDR source order and the first that holds is answered; otherwise `"other"` is
answered.

`requiredCategories(locale)` answers the categories reachable for some plain
nonnegative Integer, together with `"other"`, in the canonical order `zero`,
`one`, `two`, `few`, `many`, `other`. Each call answers a fresh frozen normal
Array. For example `ja` requires `other`; `en` requires `one`, `other`;
`es`, `pt` and `pt-PT` require `one`, `many`, `other`; `ru`, `uk`, `pl` and
`be` require `one`, `few`, `many`, `other`; `cs` and `sk` require `one`,
`few`, `other`; `ar` requires all six.

Decimal and ordinal plural rules are not provided.

## 8. Resource limits and accounting

All limits are inclusive and counted with the ordinary String `size` (Unicode
scalars) or as entries:

| Resource | Maximum |
|---|---:|
| Locale input and canonical tag length | 128 |
| Message identifier length (minimum 1) | 256 |
| Placeholder and argument name length (minimum 1) | 64 |
| Catalogs per Translator (minimum 1) | 64 |
| Message entries per Catalog | 65536 |
| Aggregate message entries per Translator | 65536 |
| Raw template length | 65536 |
| Aggregate source scalars per Catalog | 8388608 |
| Aggregate source scalars per Translator | 8388608 |
| Argument entries per translation | 256 |
| Aggregate argument scalars per translation | 1048576 |
| Rendered String scalars | 1048576 |

Source scalars count the canonical locale once per catalog occurrence and
every message identifier, plural category key and raw template once per
occurrence; repeated catalog and message occurrences are counted
independently. Argument scalars count every name and value once, including
unused arguments. Output scalars count the decoded literal scalars and every
inserted argument occurrence.

Applicable limits are checked before additional data is admitted or an
oversized result is materialized. Arithmetic is exact. Plural counts have no
magnitude limit. There is no configurable policy, instruction budget, timer or
memory quota.

## 9. Errors, validation order and control transfers

Every domain violation in this document signals a fresh ordinary generic
`Error` (an `Error` whose parent is `Error`); no new Error prototype exists.
Validation follows the orders stated in §§4–7: locale before messages,
associations in Map insertion order, and for translations the identifier,
count, arguments, lookup, kind, category and rendering in that order.

A failure exposes no partially constructed Catalog or Translator and no
partial rendered String. Errors and other control transfers raised by
deliberately overridden caller behavior propagate under the ordinary rules.

## 10. Ownership, portability and exclusions

The modules are implemented in ordinary Protos. They read no host locale,
environment, clock or filesystem and use no host locale library. Catalog
records and their Maps are ordinary frozen transferable data that follow the
existing Actor and P transfer-graph rules. Freezing a Translator introduces no
new Closure transfer guarantee: a Translator is reconstructed locally from
transferred Catalog data where needed. No JSON transport between Actors is
introduced.

The following are explicitly out of scope: number, currency, date and time
presentation; decimal and ordinal plural rules; locale aliases and locale
negotiation; catalog file formats and loading; rich message languages
(select, gender or nested formats); collation; text segmentation; Unicode
normalization; bidirectional text; shaping; and UI-specific behavior.
