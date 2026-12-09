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

"""Offline Unicode CLDR 49 cardinal plural data projection.

``python3 tools/i18n/cldr_data_projection.py generate`` writes the generated
cardinal data carrier and its generated conformance suite from the exact
retained local CLDR inputs. ``check`` regenerates both in memory, performs the
exhaustive finite-period comparison of the original and projected predicates,
and compares the bytes with the existing files without modifying anything.
Neither mode accesses the network or resolves external XML resources.
"""
from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ElementTree
from xml.parsers import expat

ROOT = Path(__file__).resolve().parent.parent.parent
UPSTREAM = Path("protos/tests/conformance/library/i18n/upstream/cldr-49")
DATA = Path("protos/lib/i18n/internal/generated/CardinalData.protos")
VECTORS = Path("protos/tests/conformance/library/i18n/generated/cardinal-vectors.protos")
CLDR_VERSION = "49"
CLDR_COMMIT = "96e54b273d2da4ec6fbad350ba19ff23fa24a588"
INPUTS = {
    "plurals.xml": "b59084796f7bf0c21f56800e98da464d336d2c49",
    "supplementalData.xml": "6eb247fa4dfd19465f48d845316c78dff2ee10e5",
    "LICENSE": "b4132054a5d2b95b6f1a4c8b511a211086023e55",
}
UPSTREAM_PATHS = {
    "plurals.xml": "common/supplemental/plurals.xml",
    "supplementalData.xml": "common/supplemental/supplementalData.xml",
    "LICENSE": "LICENSE",
}
CATEGORIES = ("zero", "one", "two", "few", "many", "other")
OPERANDS = ("n", "i", "v", "w", "f", "t", "c", "e")
INTEGER_OPERANDS = ("n", "i")
DIVISORS = frozenset((10, 100, 1000, 100000, 1000000))
EXPECTED_GROUPS = 39
EXPECTED_DIRECT_WITH_ROOT = 228
EXPECTED_DIRECT = 227
EXPECTED_QUALIFIED = ("kok-Latn", "pt-PT")
EXPECTED_PARENT_EDGES = 149
EXPECTED_UNION = 377
EXPECTED_REQUIRED = {
    "ja": ("other",),
    "en": ("one", "other"),
    "es": ("one", "many", "other"),
    "pt": ("one", "many", "other"),
    "pt-PT": ("one", "many", "other"),
    "ru": ("one", "few", "many", "other"),
    "uk": ("one", "few", "many", "other"),
    "pl": ("one", "few", "many", "other"),
    "be": ("one", "few", "many", "other"),
    "cs": ("one", "few", "other"),
    "sk": ("one", "few", "other"),
    "ar": CATEGORIES,
}
EXPECTED_RESOLUTION = {
    "pt-BR": "pt", "pt-PT": "pt-PT", "pt-AO": "pt-PT", "pt-Latn-PT": "pt-PT",
    "pt-Latn-AO": "pt-PT", "kok-Latn-IN": "kok-Latn", "hi-Latn": "en",
    "zh-Hant-MO": "zh",
}
SAMPLE_COUNTS = (0, 1, 2, 3, 5, 6, 11, 21, 100, 101, 1000000, 2000000)
LARGE_FACTORS = (10 ** 12, 10 ** 30)


class ProjectionError(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise ProjectionError(message)


# Input identity -------------------------------------------------------------

def git_blob(data):
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()


def read_inputs():
    result = {}
    for name, expected in INPUTS.items():
        path = ROOT / UPSTREAM / name
        require(path.is_file(), "missing retained CLDR input: " + str(UPSTREAM / name))
        data = path.read_bytes()
        actual = git_blob(data)
        require(actual == expected, "CLDR input identity mismatch for %s: expected %s, found %s"
                % (name, expected, actual))
        result[name] = data
    return result


def parse_xml(data, name):
    parser = expat.ParserCreate()

    def reject(*arguments):
        raise ProjectionError("entity declarations are not admitted in " + name)

    # Screen the original bytes using the public Expat API.
    # External parameter entities and external resources are never resolved.
    parser.SetParamEntityParsing(expat.XML_PARAM_ENTITY_PARSING_NEVER)
    parser.EntityDeclHandler = reject
    parser.UnparsedEntityDeclHandler = reject
    parser.ExternalEntityRefHandler = lambda *arguments: 0

    try:
        parser.Parse(data, True)
    except expat.ExpatError as error:
        raise ProjectionError(
            "invalid XML in %s: %s" % (name, error)
        ) from error

    return ElementTree.fromstring(data)


# Language-tag profile ---------------------------------------------------------

def is_letters(text):
    return all("a" <= c <= "z" or "A" <= c <= "Z" for c in text)


def is_digits(text):
    return all("0" <= c <= "9" for c in text)


def is_alphanumeric(text):
    return all("a" <= c <= "z" or "A" <= c <= "Z" or "0" <= c <= "9" for c in text)


def lower(text):
    return "".join(chr(ord(c) + 32) if "A" <= c <= "Z" else c for c in text)


def upper(text):
    return "".join(chr(ord(c) - 32) if "a" <= c <= "z" else c for c in text)


def parse_tag(tag):
    """Answers (language, script, region, variants) or raises."""
    require(2 <= len(tag) <= 128, "tag length outside the profile: " + tag)
    require(all(ord(c) < 128 for c in tag), "non-ASCII tag: " + tag)
    subtags = tag.split("-")
    require(all(subtags) and all(is_alphanumeric(s) for s in subtags), "malformed tag: " + tag)
    require(2 <= len(subtags[0]) <= 3 and is_letters(subtags[0]), "invalid language: " + tag)
    language = lower(subtags[0])
    index = 1
    script = None
    if index < len(subtags) and len(subtags[index]) == 4 and is_letters(subtags[index]):
        script = upper(subtags[index][0]) + lower(subtags[index][1:])
        index += 1
    region = None
    if index < len(subtags):
        candidate = subtags[index]
        if (len(candidate) == 2 and is_letters(candidate)) or (len(candidate) == 3 and is_digits(candidate)):
            region = upper(candidate)
            index += 1
    variants = []
    while index < len(subtags):
        candidate = subtags[index]
        valid = 5 <= len(candidate) <= 8 or (len(candidate) == 4 and is_digits(candidate[0]))
        require(valid, "invalid variant: " + tag)
        folded = lower(candidate)
        require(folded not in variants, "duplicate variant: " + tag)
        variants.append(folded)
        index += 1
    return language, script, region, tuple(variants)


def compose(language, script, region, variants=()):
    return "-".join([language] + ([script] if script else []) + ([region] if region else []) + list(variants))


def canonical_identifier(upstream):
    tag = upstream.replace("_", "-")
    require(compose(*parse_tag(tag)) == tag, "non-canonical CLDR identifier: " + upstream)
    return tag


# Plural rule grammar ----------------------------------------------------------

TOKEN = re.compile(r"\s*(?:(\.\.)|(!=)|(=)|(%)|(,)|([0-9]+)|([a-z]+))")


def tokenize(text):
    tokens = []
    position = 0
    text = text.rstrip()
    while position < len(text):
        match = TOKEN.match(text, position)
        require(match is not None and match.end() > position, "unexpected rule text: " + text)
        position = match.end()
        kinds = ("range", "!=", "=", "%", ",", "number", "word")
        for kind, value in zip(kinds, match.groups()):
            if value is not None:
                tokens.append((kind, value))
                break
    return tokens


def parse_condition(text):
    """Parses `relation (and relation)* (or ...)*` into a list of conjunctions."""
    tokens = tokenize(text)
    require(tokens, "empty explicit rule")
    position = 0

    def peek():
        return tokens[position] if position < len(tokens) else (None, None)

    def take(kind, value=None):
        nonlocal position
        token = peek()
        require(token[0] == kind and (value is None or token[1] == value),
                "malformed rule near %r in %r" % (token[1], text))
        position += 1
        return token[1]

    def number():
        value = take("number")
        require(value == "0" or not value.startswith("0"), "non-canonical number in " + text)
        return int(value)

    def relation():
        operand = take("word")
        require(operand in OPERANDS, "unexpected operand %r in %r" % (operand, text))
        divisor = None
        if peek()[0] == "%":
            take("%")
            divisor = number()
            require(divisor > 0, "non-positive modulo divisor in " + text)
            require(divisor in DIVISORS, "unexpected modulo divisor %d in %r" % (divisor, text))
        operator = peek()[0]
        require(operator in ("=", "!="), "unknown operator in " + text)
        take(operator)
        items = []
        while True:
            low = number()
            high = low
            if peek()[0] == "range":
                take("range")
                high = number()
                require(low <= high, "invalid range in " + text)
            items.append((low, high))
            if peek()[0] != ",":
                break
            take(",")
        return (operand, divisor, operator == "!=", tuple(items))

    disjunction = []
    while True:
        conjunction = [relation()]
        while peek() == ("word", "and"):
            take("word", "and")
            conjunction.append(relation())
        disjunction.append(tuple(conjunction))
        if peek() == ("word", "or"):
            take("word", "or")
            continue
        break
    require(position == len(tokens), "trailing rule text in " + text)
    return tuple(disjunction)


def relation_holds(relation, operands):
    operand, divisor, negated, items = relation
    value = operands[operand]
    if divisor is not None:
        value = value % divisor
    member = any(low <= value <= high for low, high in items)
    return member != negated


def original_holds(condition, count):
    operands = {name: 0 for name in OPERANDS}
    operands["n"] = count
    operands["i"] = count
    return any(all(relation_holds(r, operands) for r in conjunction) for conjunction in condition)


def project_condition(condition):
    """Constant-folds the zero-valued operands. Answers True, False or a
    tuple of conjunctions whose relations all use n or i."""
    zero = {name: 0 for name in OPERANDS}
    result = []
    for conjunction in condition:
        kept = []
        false = False
        for relation in conjunction:
            if relation[0] in INTEGER_OPERANDS:
                kept.append(("n",) + relation[1:])
            elif not relation_holds(relation, zero):
                false = True
                break
        if false:
            continue
        if not kept:
            return True
        result.append(tuple(kept))
    if not result:
        return False
    return tuple(result)


def projected_holds(projection, count):
    if projection is True or projection is False:
        return projection
    operands = {"n": count}
    return any(all(relation_holds(r, operands) for r in conjunction) for conjunction in projection)


def protos_relation(relation):
    _, divisor, negated, items = relation
    subject = "n" if divisor is None else "(n %% %d)" % divisor
    tests = []
    for low, high in items:
        if low == high:
            tests.append("(%s == %d)" % (subject, low))
        else:
            tests.append("((%s >= %d) && (%s <= %d))" % (subject, low, subject, high))
    member = tests[0] if len(tests) == 1 else "(" + " || ".join(tests) + ")"
    return "!" + member if negated else member


def protos_predicate(projection):
    if projection is True:
        return "true"
    disjuncts = []
    for conjunction in projection:
        parts = [protos_relation(r) for r in conjunction]
        disjuncts.append(parts[0] if len(parts) == 1 else "(" + " && ".join(parts) + ")")
    return disjuncts[0] if len(disjuncts) == 1 else " || ".join(disjuncts)


def strip_samples(text):
    marker = text.find("@")
    return (text if marker < 0 else text[:marker]).strip()


# CLDR inputs ------------------------------------------------------------------

def read_groups(root):
    plurals = [element for element in root if element.tag == "plurals"]
    require(len(plurals) == 1 and plurals[0].get("type") == "cardinal",
            "expected exactly one cardinal plurals block")
    groups = []
    direct = {}
    for element in plurals[0]:
        require(element.tag == "pluralRules", "unsupported plurals element: " + element.tag)
        identifiers = element.get("locales", "").split()
        require(identifiers, "plural rule group without locales")
        rules = []
        seen = []
        for rule in element:
            require(rule.tag == "pluralRule" and len(rule) == 0, "unsupported pluralRules child")
            category = rule.get("count")
            require(category in CATEGORIES, "unknown category: %r" % category)
            require(category not in seen, "duplicate category: " + category)
            require(not seen or CATEGORIES.index(category) > CATEGORIES.index(seen[-1]),
                    "non-canonical category order")
            seen.append(category)
            text = strip_samples(rule.text or "")
            if category == "other":
                require(text == "", "non-empty other rule")
            else:
                require(text != "", "empty explicit rule for " + category)
                rules.append((category, parse_condition(text)))
        require(seen and seen[-1] == "other", "missing final other rule")
        index = len(groups)
        for identifier in identifiers:
            require(identifier not in direct, "duplicate direct locale key: " + identifier)
            direct[identifier] = index
        groups.append({"identifiers": identifiers, "rules": rules})
    return groups, direct


def read_parents(root):
    blocks = [element for element in root if element.tag == "parentLocales"]
    main = [element for element in blocks if element.get("component") is None]
    require(len(main) == 1, "expected exactly one main parentLocales block")
    for block in blocks:
        if block.get("component") == "plurals":
            require(len(block) == 0, "the plurals parentLocales block is not empty")
    parents = {}
    for entry in main[0]:
        require(entry.tag == "parentLocale", "unsupported parentLocales child: " + entry.tag)
        parent = entry.get("parent")
        require(parent, "parentLocale without parent")
        if parent == "root":
            continue
        require(entry.get("localeRules") is None, "unsupported non-root localeRules entry")
        locales = entry.get("locales", "").split()
        require(locales, "parentLocale without locales")
        for child in locales:
            require(child not in parents, "duplicate parent locale key: " + child)
            parents[child] = parent
    return parents


# Analysis -----------------------------------------------------------------------

def group_bounds(group):
    maximum = 0
    period = 1
    divisors = set()
    for _, condition in group["rules"]:
        for conjunction in condition:
            for operand, divisor, _, items in conjunction:
                if operand not in INTEGER_OPERANDS:
                    continue
                if divisor is None:
                    maximum = max(maximum, max(high for _, high in items))
                else:
                    divisors.add(divisor)
    if divisors:
        period = max(divisors)
        require(all(period % divisor == 0 for divisor in divisors), "modulo divisors do not divide the period")
    return maximum, period


def analyze(group, exhaustive):
    """Answers the reachable categories and the domain size. Validates that no
    two explicit categories overlap; with `exhaustive`, also compares every
    projected predicate with its original over the complete domain."""
    maximum, period = group_bounds(group)
    projections = [(category, project_condition(condition)) for category, condition in group["rules"]]
    reachable = set()
    for count in range(0, maximum + period + 1):
        matched = [category for category, condition in group["rules"] if original_holds(condition, count)]
        require(len(matched) <= 1, "overlapping categories %r at %d" % (matched, count))
        reachable.add(matched[0] if matched else "other")
        if exhaustive:
            projected = [category for category, projection in projections if projected_holds(projection, count)]
            require(projected == matched, "projection differs from the original rules at %d" % count)
    return reachable, maximum, period, maximum + period + 1


def resolve(tag, direct, parents):
    language, script, region, _ = parse_tag(tag)

    def walk(language, script, region):
        key = compose(language, script, region)
        if key in direct:
            return key
        if key in parents:
            return walk(*parse_tag(parents[key])[:3])
        if script and region:
            regional = compose(language, None, region)
            if regional in direct or regional in parents:
                found = walk(language, None, region)
                if found is not None:
                    return found
        if region:
            return walk(language, script, None)
        if script:
            return walk(language, None, None)
        return None

    return walk(language, script, region)


# Rendering ------------------------------------------------------------------------

def string(text):
    require(all(32 <= ord(c) < 127 and c not in "\"\\" for c in text), "unexpected literal text")
    return '"' + text + '"'


def string_array(values):
    return "[" + ", ".join(string(value) for value in values) + "]"


def render_data(groups, projections, required, direct, parents):
    lines = [
        "// Generated by tools/i18n/cldr_data_projection.py; do not edit.",
        "// Unicode CLDR %s cardinal plural rules and explicit parent locales projected" % CLDR_VERSION,
        "// to plain nonnegative Integers from commit %s." % CLDR_COMMIT,
        "// Unicode License V3 applies; see THIRD_PARTY_NOTICES.md.",
        "// Source provenance and license: " + str(UPSTREAM.parent) + "/",
        "",
        "version: " + string(CLDR_VERSION),
        "",
    ]
    for index, group in enumerate(groups):
        lines.append("// " + " ".join(canonical_identifier(i) if i != "root" else i for i in group["identifiers"]))
        lines.append("group%d: [" % index)
        rules = projections[index]
        for position, (category, projection) in enumerate(rules):
            separator = "," if position + 1 < len(rules) else ""
            lines.append("    [%s, (n) => { %s }]%s" % (
                string(category), protos_predicate(projection), separator))
        lines.append("]")
        lines.append("for(rule in group%d) { rule.freeze() }" % index)
        lines.append("group%d.freeze()" % index)
        lines.append("required%d: %s" % (index, string_array(required[index])))
        lines.append("required%d.freeze()" % index)
        lines.append("")
    names = ", ".join("group%d" % index for index in range(len(groups)))
    lines.append("groups: Array(%s)" % names)
    lines.append("groups.freeze()")
    names = ", ".join("required%d" % index for index in range(len(groups)))
    lines.append("required: Array(%s)" % names)
    lines.append("required.freeze()")
    lines.append("")
    lines.append("direct: Map()")
    for key in sorted(direct):
        lines.append("direct[%s] = %d" % (string(key), direct[key]))
    lines.append("direct.freeze()")
    lines.append("")
    lines.append("parents: Map()")
    for key in sorted(parents):
        lines.append("parents[%s] = %s" % (string(key), string(parents[key])))
    lines.append("parents.freeze()")
    return "\n".join(lines) + "\n"


def expected_category(group, count):
    for category, condition in group["rules"]:
        if original_holds(condition, count):
            return category
    return "other"


def group_vectors(group, maximum, period):
    counts = set(range(0, min(maximum + period, 120) + 1))
    for _, condition in group["rules"]:
        for conjunction in condition:
            for operand, divisor, _, items in conjunction:
                if operand not in INTEGER_OPERANDS:
                    continue
                for low, high in items:
                    for edge in (low, high):
                        for delta in (-1, 0, 1):
                            value = edge + delta
                            if value < 0:
                                continue
                            counts.add(value)
                            if divisor is not None:
                                counts.add(value + divisor)
                                counts.add(value + 7 * divisor)
    for value in (maximum, maximum + 1, period - 1, period, period + 1, maximum + period):
        if value >= 0:
            counts.add(value)
    beyond = sorted(count for count in counts if count > maximum)[:24]
    for base in beyond:
        for factor in LARGE_FACTORS:
            shifted = base + period * factor
            require(expected_category(group, shifted) == expected_category(group, base),
                    "period shift changes the category")
            counts.add(shifted)
    return [(count, expected_category(group, count)) for count in sorted(counts)]


def vector_literal(vectors):
    return "[" + ", ".join("[%d, %s]" % (count, string(category)) for count, category in vectors) + "]"


def render_vectors(groups, bounds, required, direct, parents):
    lines = [
        "// Generated by tools/i18n/cldr_data_projection.py; do not edit.",
        "// Unicode CLDR %s cardinal plural expectations derived independently from the" % CLDR_VERSION,
        "// original rules at commit %s. Unicode License V3 applies." % CLDR_COMMIT,
        "",
        "Assertions: import(\"std:test/assertions\")",
        "Test: import(\"std:test/test\")",
        "Plural: import(\"std:i18n/plural\")",
        "",
        "requireRequired: (locale, expected) => {",
        "    actual: Plural.requiredCategories(locale)",
        "    Assertions.require(actual.size() == expected.size())",
        "    i: 0",
        "    while(i < expected.size()) {",
        "        Assertions.require(actual[i] == expected[i])",
        "        i = i + 1",
        "    }",
        "}",
        "",
        "requireVectors: (locale, vectors) => {",
        "    for(vector in vectors) {",
        "        Assertions.require(Plural.category(locale, vector[0]) == vector[1])",
        "    }",
        "    true",
        "}",
        "",
        "tests: [",
    ]
    for index, group in enumerate(groups):
        keys = sorted(canonical_identifier(i) for i in group["identifiers"] if i != "root")
        require(keys, "group without admitted locale")
        maximum, period = bounds[index]
        vectors = group_vectors(group, maximum, period)
        lines.append("    Test(%s, () => {" % string("cardinal group %d represented by %s" % (index, keys[0])))
        lines.append("        requireRequired(%s, %s)" % (string(keys[0]), string_array(required[index])))
        lines.append("        requireVectors(%s, %s)" % (string(keys[0]), vector_literal(vectors)))
        lines.append("    }),")

    def sampled(key, group):
        return [(count, expected_category(groups[group], count)) for count in SAMPLE_COUNTS]

    keys = sorted(direct)
    for start in range(0, len(keys), 40):
        chunk = keys[start:start + 40]
        lines.append("    Test(%s, () => {" % string("direct locale keys %s through %s" % (chunk[0], chunk[-1])))
        for key in chunk:
            lines.append("        requireRequired(%s, %s)" % (string(key), string_array(required[direct[key]])))
            lines.append("        requireVectors(%s, %s)" % (string(key), vector_literal(sampled(key, direct[key]))))
        lines.append("    }),")
    children = sorted(parents)
    for start in range(0, len(children), 40):
        chunk = children[start:start + 40]
        lines.append("    Test(%s, () => {" % string("explicit parent edges %s through %s" % (chunk[0], chunk[-1])))
        for child in chunk:
            target = resolve(child, direct, parents)
            group = direct[target]
            lines.append("        requireRequired(%s, %s)" % (string(child), string_array(required[group])))
            lines.append("        requireVectors(%s, %s)" % (string(child), vector_literal(sampled(child, group))))
        lines.append("    }),")
    lines[-1] = lines[-1].removesuffix(",")
    lines.append("]")
    lines.append("tests.freeze()")
    return "\n".join(lines) + "\n"


# Projection -------------------------------------------------------------------------

def project(exhaustive):
    inputs = read_inputs()
    groups, upstream_direct = read_groups(parse_xml(inputs["plurals.xml"], "plurals.xml"))
    upstream_parents = read_parents(parse_xml(inputs["supplementalData.xml"], "supplementalData.xml"))

    require(len(groups) == EXPECTED_GROUPS, "expected %d rule groups, found %d" % (EXPECTED_GROUPS, len(groups)))
    require(len(upstream_direct) == EXPECTED_DIRECT_WITH_ROOT,
            "expected %d direct identifiers, found %d" % (EXPECTED_DIRECT_WITH_ROOT, len(upstream_direct)))
    require("root" in upstream_direct, "root is absent from the direct identifiers")
    direct = {canonical_identifier(key): group for key, group in upstream_direct.items() if key != "root"}
    require(len(direct) == EXPECTED_DIRECT, "expected %d admitted direct keys" % EXPECTED_DIRECT)
    qualified = tuple(sorted(key for key in direct if "-" in key))
    require(qualified == EXPECTED_QUALIFIED, "unexpected qualified direct keys: %r" % (qualified,))
    parents = {canonical_identifier(key): canonical_identifier(value) for key, value in upstream_parents.items()}
    require(len(parents) == EXPECTED_PARENT_EDGES,
            "expected %d parent edges, found %d" % (EXPECTED_PARENT_EDGES, len(parents)))
    for child in parents:
        visited = {child}
        current = child
        while current in parents:
            current = parents[current]
            require(current not in visited, "parent cycle at " + child)
            visited.add(current)
    union = set(direct) | set(parents) | set(parents.values())
    require(len(union) == EXPECTED_UNION, "expected %d distinct identifiers, found %d" % (EXPECTED_UNION, len(union)))
    for identifier in sorted(union):
        require(resolve(identifier, direct, parents) is not None, "unresolvable identifier: " + identifier)
    require(all(len(group["identifiers"]) - (1 if "root" in group["identifiers"] else 0) > 0 for group in groups),
            "a rule group has no admitted locale")

    projections = []
    required = []
    bounds = []
    representatives = 0
    for group in groups:
        reachable, maximum, period, size = analyze(group, exhaustive)
        representatives += size
        bounds.append((maximum, period))
        required.append(tuple(category for category in CATEGORIES if category in reachable or category == "other"))
        projections.append([(category, projection) for category, projection in
                            ((c, project_condition(condition)) for c, condition in group["rules"])
                            if projection is not False])
    for tag, expected in EXPECTED_REQUIRED.items():
        require(required[direct[resolve(tag, direct, parents)]] == expected, "unexpected categories for " + tag)
    for tag, expected in EXPECTED_RESOLUTION.items():
        require(resolve(tag, direct, parents) == expected, "unexpected resolution for " + tag)
    require(resolve("zz-ZZ", direct, parents) is None, "unknown languages must not resolve")
    print("cldr-%s: %d groups, %d direct keys, %d parent edges, %d identifiers, %d representatives"
          % (CLDR_VERSION, len(groups), len(direct), len(parents), len(union), representatives))
    return {
        DATA: render_data(groups, projections, required, direct, parents).encode("utf-8"),
        VECTORS: render_vectors(groups, bounds, required, direct, parents).encode("utf-8"),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("generate", "check"))
    args = parser.parse_args()
    try:
        projected = project(exhaustive=args.mode == "check")
        stale = []
        for relative, expected in projected.items():
            path = ROOT / relative
            if args.mode == "generate":
                path.parent.mkdir(parents=True, exist_ok=True)
                with open(path, "wb") as output:
                    output.write(expected)
            elif not path.is_file() or path.read_bytes() != expected:
                stale.append(str(relative))
        if stale:
            raise ProjectionError("stale generated files:\n" + "\n".join(stale))
    except (ValueError, KeyError, UnicodeError, OSError, ElementTree.ParseError) as error:
        print(str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
