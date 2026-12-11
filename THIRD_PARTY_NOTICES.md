# Third-Party Notices

## Unicode Character Database 17.0.0

`src/main/resources/com/guillermomolina/protos/lexer/unicode17.bin` is generated
from the Unicode Character Database, Version 17.0.0.

`protos/lib/source/internal/UnicodeData.protos` is a generated guest data
carrier holding literal Integer tables generated deterministically from
`unicode17.bin` by `tools/generate_unicode17_data.py`, as an exact, reversible
transformation of that payload. It contains Unicode
data only and is subject to the same notice below; the Protos Adaptive Public
License notice does not apply to that generated data.

`protos/lib/text/graphemes/internal/UnicodeData.protos` is generated solely
from the six checked-in Unicode 17.0.0 property inputs under
`src/test/resources/unicode/17.0.0/`. It records their sizes and SHA-256 hashes.
Those inputs, `GraphemeBreakTest.txt` and the generated grapheme tables are
Unicode data subject to this same notice, without a Protos APL notice.

UNICODE LICENSE V3

COPYRIGHT AND PERMISSION NOTICE

Copyright © 1991-2026 Unicode, Inc.

NOTICE TO USER: Carefully read the following legal agreement. BY
DOWNLOADING, INSTALLING, COPYING OR OTHERWISE USING DATA FILES, AND/OR
SOFTWARE, YOU UNEQUIVOCALLY ACCEPT, AND AGREE TO BE BOUND BY, ALL OF THE
TERMS AND CONDITIONS OF THIS AGREEMENT. IF YOU DO NOT AGREE, DO NOT
DOWNLOAD, INSTALL, COPY, DISTRIBUTE OR USE THE DATA FILES OR SOFTWARE.

Permission is hereby granted, free of charge, to any person obtaining a
copy of data files and any associated documentation (the "Data Files") or
software and any associated documentation (the "Software") to deal in
the Data Files or Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, and/or sell
copies of the Data Files or Software, and to permit persons to whom the
Data Files or Software are furnished to do so, provided that either (a)
this copyright and permission notice appear with all copies of the Data
Files or Software, or (b) this copyright and permission notice appear in
associated Documentation.

THE DATA FILES AND SOFTWARE ARE PROVIDED "AS IS", WITHOUT WARRANTY OF ANY
KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT OF
THIRD PARTY RIGHTS.

IN NO EVENT SHALL THE COPYRIGHT HOLDER OR HOLDERS INCLUDED IN THIS NOTICE
BE LIABLE FOR ANY CLAIM, OR ANY SPECIAL INDIRECT OR CONSEQUENTIAL DAMAGES,
OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS,
WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION,
ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THE DATA
FILES OR SOFTWARE.

Except as contained in this notice, the name of a copyright holder shall
not be used in advertising or otherwise to promote the sale, use or other
dealings in these Data Files or Software without prior written
authorization of the copyright holder.

## toml-test v2.2.0

`protos/tests/conformance/library/toml/official/upstream/v2.2.0/` retains
test fixtures of [toml-test](https://github.com/toml-lang/toml-test) release
v2.2.0 (commit `ce08da1ddb075d1c7596d663c7fcba9a2ae02c5c`), selected by
`tests/files-toml-1.1.0`. The generated suite sources in
`protos/tests/conformance/library/toml/official/suite/` (except the
Protos-owned `Harness.protos`) are derived from those fixtures. Both are
conformance test data; they ship with the bundled `protos/tests` corpus
together with the retained upstream `LICENSE`.

```text
The MIT License (MIT)

Copyright (c) 2018 TOML authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## Markdown upstream data and conformance sources

The Markdown implementation's generated Unicode and named-entity data and its
conformance fixtures are projected only from the exact retained local inputs
described in
[`protos/tests/conformance/library/markdown/official/upstream/README.md`](protos/tests/conformance/library/markdown/official/upstream/README.md).
The original inputs and applicable notices are retained alongside
`PROVENANCE.json` and `SHA256SUMS` in that directory. The generated
sources retain the corresponding upstream attribution.

CommonMark 0.31.2 and published GFM 0.29 specification examples retain CC BY-SA
4.0 attribution. Unicode 17.0.0 category and full-folding data retain Unicode
License V3 (the notice above applies). The retained WHATWG notice identifies
CC BY 4.0 publication terms and BSD 3-Clause terms for portions incorporated
into source code. The cmark 0.31.2 entity table at commit
`eec0eeba6d31189fd828314576494566d539b1e3` is an independent comparison input
whose actual upstream notices must accompany it. The generator requires local
original licenses before emitting data, provenance or fixture sources. These
materials must not be relabeled as original Protos APL material.

## Unicode CLDR 49 plural data

The internationalization library's cardinal plural data is projected from
Unicode CLDR (Common Locale Data Repository) version 49, at upstream commit
`96e54b273d2da4ec6fbad350ba19ff23fa24a588`. This is separate from the Unicode
Character Database 17.0.0 data above, whose version and notice are unchanged.

The exact original inputs are retained unchanged under
`protos/tests/conformance/library/i18n/upstream/cldr-49/`:

| Retained file | Upstream path | Git blob |
|---|---|---|
| `plurals.xml` | `common/supplemental/plurals.xml` | `b59084796f7bf0c21f56800e98da464d336d2c49` |
| `supplementalData.xml` | `common/supplemental/supplementalData.xml` | `6eb247fa4dfd19465f48d845316c78dff2ee10e5` |
| `LICENSE` | `LICENSE` | `b4132054a5d2b95b6f1a4c8b511a211086023e55` |

`tools/i18n/cldr_data_projection.py` generates
`protos/lib/i18n/internal/generated/CardinalData.protos` (the runtime cardinal
data carrier) and
`protos/tests/conformance/library/i18n/generated/cardinal-vectors.protos` (a
generated conformance projection) from those inputs. Both generated files
contain Unicode CLDR data only, carry upstream attribution, and are subject to
the Unicode License V3 terms in the retained `LICENSE` (the notice in the
Unicode Character Database section above reproduces those terms); the Protos
Adaptive Public License notice does not apply to them, to the original XML or
to the retained upstream `LICENSE`. See
[`protos/tests/conformance/library/i18n/upstream/README.md`](protos/tests/conformance/library/i18n/upstream/README.md).
