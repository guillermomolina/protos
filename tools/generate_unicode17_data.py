# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/guillermomolina/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

from __future__ import annotations

import argparse
import io
import struct
import urllib.request
import zipfile
from pathlib import Path

VERSION = "17.0.0"
URL = f"https://www.unicode.org/Public/{VERSION}/ucd/UCD.zip"
OUTPUT = Path("src/main/resources/com/guillermomolina/protos/lexer/unicode17.bin")
GUEST_OUTPUT = Path("protos/lib/source/internal/UnicodeData.protos")
MAGIC = 0x50543137
MAX_SCALAR = 0x10FFFF
COMPOSITION_KEY_FACTOR = 2097152
GUEST_VALUES_PER_LINE = 12
TABLE_NAMES = (
    "xidStartRanges",
    "xidContinueRanges",
    "combiningRanges",
    "decompositionScalars",
    "decompositionOffsets",
    "decompositionData",
    "compositionKeys",
    "compositionValues",
)


def parse_range(text):
    if ".." in text:
        first, last = text.split("..", 1)
        return int(first, 16), int(last, 16)
    value = int(text, 16)
    return value, value


def merge_ranges(ranges):
    merged = []
    for start, end in sorted(ranges):
        if merged and start <= merged[-1][1] + 1:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return [tuple(entry) for entry in merged]


def property_ranges(text, name):
    result = []
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line or ";" not in line:
            continue
        code_field, prop = (part.strip() for part in line.split(";", 1))
        if prop == name:
            result.append(parse_range(code_field))
    return merge_ranges(result)


def unicode_data(text):
    combining = {}
    decompositions = {}
    pending = None
    for line in text.splitlines():
        fields = line.split(";")
        cp = int(fields[0], 16)
        name = fields[1]
        ccc = int(fields[3])
        decomposition = fields[5]

        if name.endswith(", First>"):
            pending = (cp, ccc)
            continue
        if name.endswith(", Last>"):
            start, range_ccc = pending
            if ccc != range_ccc:
                raise RuntimeError("UnicodeData range CCC mismatch")
            if ccc:
                for value in range(start, cp + 1):
                    combining[value] = ccc
            pending = None
            continue

        if ccc:
            combining[cp] = ccc
        if decomposition and not decomposition.startswith("<"):
            decompositions[cp] = tuple(int(value, 16) for value in decomposition.split())
    return combining, decompositions


def combining_ranges(values):
    result = []
    for cp, ccc in sorted(values.items()):
        if result and cp == result[-1][1] + 1 and ccc == result[-1][2]:
            result[-1][1] = cp
        else:
            result.append([cp, cp, ccc])
    return [tuple(entry) for entry in result]


def full_composition_exclusions(text):
    result = set()
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line or ";" not in line:
            continue
        code_field, prop = (part.strip() for part in line.split(";", 1))
        if prop != "Full_Composition_Exclusion":
            continue
        start, end = parse_range(code_field)
        result.update(range(start, end + 1))
    return result


def write_int(stream, value):
    stream.write(struct.pack(">i", value))


def write_entries(stream, entries):
    write_int(stream, len(entries))
    for entry in entries:
        for value in entry:
            write_int(stream, value)


def build_payload(archive):
    """Builds the one canonical binary payload from the UCD archive."""
    derived = archive.read("DerivedCoreProperties.txt").decode()
    if not derived.startswith("# DerivedCoreProperties-17.0.0.txt"):
        raise RuntimeError("Unexpected Unicode data version")

    xid_start = property_ranges(derived, "XID_Start")
    xid_continue = property_ranges(derived, "XID_Continue")
    combining, decompositions = unicode_data(archive.read("UnicodeData.txt").decode())
    ccc_ranges = combining_ranges(combining)
    exclusions = full_composition_exclusions(
        archive.read("DerivedNormalizationProps.txt").decode()
    )

    compositions = []
    for composite, decomposition in decompositions.items():
        if len(decomposition) == 2 and composite not in exclusions:
            first, second = decomposition
            compositions.append(((first << 21) | second, first, second, composite))
    compositions.sort()

    stream = io.BytesIO()
    for value in (MAGIC, 17, 0, 0):
        write_int(stream, value)
    write_entries(stream, xid_start)
    write_entries(stream, xid_continue)
    write_entries(stream, ccc_ranges)

    ordered = sorted(decompositions.items())
    write_int(stream, len(ordered))
    write_int(stream, sum(len(parts) for _, parts in ordered))
    for cp, parts in ordered:
        write_int(stream, cp)
        write_int(stream, len(parts))
        for part in parts:
            write_int(stream, part)

    write_int(stream, len(compositions))
    for _, first, second, composite in compositions:
        write_int(stream, first)
        write_int(stream, second)
        write_int(stream, composite)

    return stream.getvalue()


class _WordReader:
    """Sequential big-endian 32-bit word reader with bounds checked first."""

    def __init__(self, payload):
        self.payload = payload
        self.offset = 0

    def require(self, words):
        if words < 0 or self.offset + words * 4 > len(self.payload):
            raise RuntimeError("Truncated Unicode payload")

    def word(self):
        self.require(1)
        value = struct.unpack_from(">i", self.payload, self.offset)[0]
        self.offset += 4
        return value

    def count(self):
        value = self.word()
        if value < 0:
            raise RuntimeError("Negative Unicode payload quantity")
        return value

    def scalar(self):
        value = self.word()
        if value < 0 or value > MAX_SCALAR or 0xD800 <= value <= 0xDFFF:
            raise RuntimeError("Invalid Unicode scalar in payload")
        return value


def _decode_ranges(reader, width):
    count = reader.count()
    reader.require(count * width)
    values = []
    previous = -1
    for _ in range(count):
        low = reader.scalar()
        high = reader.scalar()
        if low <= 0xDFFF and high >= 0xD800:
            raise RuntimeError("Unicode range intersects surrogate code points")
        if low <= previous or high < low:
            raise RuntimeError("Unicode ranges are not ascending and disjoint")
        values.append(low)
        values.append(high)
        if width == 3:
            combining = reader.word()
            if combining < 1 or combining > 254:
                raise RuntimeError("Invalid canonical combining class")
            values.append(combining)
        previous = high
    return values


def decode_payload(payload):
    """Decodes and fully validates the binary payload into the eight tables."""
    reader = _WordReader(payload)
    header = [reader.word() for _ in range(4)]
    if header != [MAGIC, 17, 0, 0]:
        raise RuntimeError("Unexpected Unicode payload header")

    tables = {
        "xidStartRanges": _decode_ranges(reader, 2),
        "xidContinueRanges": _decode_ranges(reader, 2),
        "combiningRanges": _decode_ranges(reader, 3),
    }

    decomposition_count = reader.count()
    entry_count = reader.count()
    reader.require(decomposition_count * 2 + entry_count)
    scalars = []
    offsets = []
    data = []
    previous = -1
    for _ in range(decomposition_count):
        composite = reader.scalar()
        length = reader.count()
        if composite <= previous:
            raise RuntimeError("Unicode decompositions are not ascending")
        if length < 1 or len(data) + length > entry_count:
            raise RuntimeError("Corrupt Unicode decomposition length")
        reader.require(length)
        scalars.append(composite)
        offsets.append(len(data))
        for _ in range(length):
            data.append(reader.scalar())
        previous = composite
    if len(data) != entry_count:
        raise RuntimeError("Corrupt Unicode decomposition data")
    offsets.append(len(data))
    tables["decompositionScalars"] = scalars
    tables["decompositionOffsets"] = offsets
    tables["decompositionData"] = data

    composition_count = reader.count()
    reader.require(composition_count * 3)
    keys = []
    values = []
    previous = -1
    for _ in range(composition_count):
        first = reader.scalar()
        second = reader.scalar()
        composed = reader.scalar()
        key = first * COMPOSITION_KEY_FACTOR + second
        if key <= previous:
            raise RuntimeError("Unicode compositions are not ascending")
        keys.append(key)
        values.append(composed)
        previous = key
    tables["compositionKeys"] = keys
    tables["compositionValues"] = values

    if reader.offset != len(payload):
        raise RuntimeError("Unicode payload has trailing or missing bytes")
    return tables


def _payload_counts(tables):
    """Returns the section counts of validated tables."""
    return {
        "xid_start": len(tables["xidStartRanges"]) // 2,
        "xid_continue": len(tables["xidContinueRanges"]) // 2,
        "ccc": len(tables["combiningRanges"]) // 3,
        "decompositions": len(tables["decompositionScalars"]),
        "decomposition_entries": len(tables["decompositionData"]),
        "compositions": len(tables["compositionKeys"]),
    }


def verify_payload(payload):
    """Checks the payload structure and answers its section counts."""
    return _payload_counts(decode_payload(payload))


def _render_table(name, values):
    lines = [f"{name}: ["]
    rows = []
    for start in range(0, len(values), GUEST_VALUES_PER_LINE):
        row = values[start:start + GUEST_VALUES_PER_LINE]
        rows.append("    " + ", ".join(str(value) for value in row))
    if rows:
        lines.append(",\n".join(rows))
    lines.append("]")
    lines.append(f"{name}.freeze()")
    return lines


def render_guest_carrier(payload):
    """Renders the generated Protos data carrier for the exact payload."""
    tables = decode_payload(payload)
    counts = _payload_counts(tables)
    element_count = sum(len(tables[name]) for name in TABLE_NAMES)
    lines = [
        "// Generated by tools/generate_unicode17_data.py; do not edit.",
        "// Generated data: Unicode Character Database, Version 17.0.0.",
        "// The tables below are an exact, reversible transformation of",
        "// src/main/resources/com/guillermomolina/protos/lexer/unicode17.bin",
        f"// ({len(payload)} bytes, {counts['xid_start']} XID_Start ranges,",
        f"// {counts['xid_continue']} XID_Continue ranges, {counts['ccc']} combining-class ranges,",
        f"// {counts['decompositions']} canonical decompositions, "
        f"{counts['decomposition_entries']} decomposition entries,",
        f"// {counts['compositions']} composition triples), validated by the generator",
        f"// and materialized as {len(TABLE_NAMES)} frozen Arrays of {element_count} Integers.",
        "//",
        "// Unicode data is subject to the Unicode License V3:",
        "// Copyright © 1991-2026 Unicode, Inc.",
        "// See THIRD_PARTY_NOTICES.md (Unicode Character Database 17.0.0) for the",
        "// complete copyright and permission notice, which applies to this data.",
        "",
        'version: "17.0.0"',
        f"byteCount: {len(payload)}",
    ]
    for name in TABLE_NAMES:
        lines.append("")
        lines.extend(_render_table(name, tables[name]))
    lines.append("")
    return "\n".join(lines)


def write_guest_carrier(payload):
    GUEST_OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    GUEST_OUTPUT.write_text(render_guest_carrier(payload), encoding="utf-8", newline="\n")
    print(f"generated {GUEST_OUTPUT}")


def main():
    parser = argparse.ArgumentParser(description="Generate Protos Unicode 17.0.0 data.")
    parser.add_argument(
        "--guest-carrier-from-binary",
        action="store_true",
        help=(
            "offline: read the existing repository binary and write only the "
            "generated Protos data carrier"
        ),
    )
    options = parser.parse_args()

    if options.guest_carrier_from_binary:
        write_guest_carrier(OUTPUT.read_bytes())
        return

    request = urllib.request.Request(URL, headers={"User-Agent": "Protos Unicode generator"})
    with urllib.request.urlopen(request, timeout=60) as response:
        archive = zipfile.ZipFile(io.BytesIO(response.read()))

    payload = build_payload(archive)
    verify_payload(payload)

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_bytes(payload)
    print(f"generated {OUTPUT}")
    write_guest_carrier(payload)


if __name__ == "__main__":
    main()
