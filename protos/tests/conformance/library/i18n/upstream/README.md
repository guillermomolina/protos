# Unicode CLDR 49 inputs for std:i18n plural data

This directory retains the exact original Unicode CLDR 49 files from which
`tools/i18n/cldr_data_projection.py` projects the cardinal plural data of
`std:i18n/plural`. They are upstream material under the Unicode License V3 in
`cldr-49/LICENSE`, not Protos Adaptive Public License material, and they are
not part of the shipped Standard Library source tree.

## Inputs

Upstream commit: `96e54b273d2da4ec6fbad350ba19ff23fa24a588`.

| Retained file | Upstream path | Git blob identity |
|---|---|---|
| `cldr-49/plurals.xml` | `common/supplemental/plurals.xml` | `b59084796f7bf0c21f56800e98da464d336d2c49` |
| `cldr-49/supplementalData.xml` | `common/supplemental/supplementalData.xml` | `6eb247fa4dfd19465f48d845316c78dff2ee10e5` |
| `cldr-49/LICENSE` | `LICENSE` | `b4132054a5d2b95b6f1a4c8b511a211086023e55` |

The identity of each file is the Git blob SHA-1 of
`b"blob " + decimal_byte_length + b"\0" + original_bytes`. The bytes must
remain exactly as published; the generator refuses to run on any mismatch.

## Outputs

- `protos/lib/i18n/internal/generated/CardinalData.protos`: frozen direct
  locale-to-group and explicit parent Maps, the ordered group predicate table,
  the required-category Arrays and the data version.
- `protos/tests/conformance/library/i18n/generated/cardinal-vectors.protos`:
  generated conformance tests whose expectations are evaluated from the
  original rules.

## Regeneration

```sh
python3 tools/i18n/cldr_data_projection.py generate
python3 tools/i18n/cldr_data_projection.py check
```

Both modes are offline: they use only the Python standard library, never
access the network and never resolve external XML entities or DTDs. `generate`
writes only the two outputs. `check` regenerates both in memory, compares them
byte for byte with the existing files without modifying anything, and
additionally compares every original (unsimplified) predicate with its
projected Integer predicate over the complete finite-period domain of every
group.

## Verified inventory

The generator verifies, and fails unless it finds exactly:

- 39 cardinal plural rule groups;
- 228 direct locale identifiers including `root`, hence 227 admitted non-root
  direct keys, of which exactly two are qualified (`kok-Latn`, `pt-PT`);
- 149 explicit non-root parent edges from the main `parentLocales` block
  (root-target entries are ignored; the `plurals` component block is empty);
- 377 distinct identifiers in the union of direct keys, parent keys and parent
  values, all canonical under the approved language-tag profile, acyclic, and
  resolvable to a rule group.

## Finite-period analysis

The rules are specialized to plain nonnegative Integers (`n = i = count`,
`v = w = f = t = c = e = 0`). For each group, `M` is the largest upper endpoint
of a non-modular `n`/`i` relation (zero when absent) and `P` the largest
modulo divisor (one when absent); every divisor must divide `P`. Beyond `M`
the non-modular relations are constant and the modular relations repeat with
period `P`, so the counts `0` through `M + P` represent every Integer. Over
that domain the generator verifies that no two explicit categories overlap
and computes each group's reachable categories; `other` is always required.
