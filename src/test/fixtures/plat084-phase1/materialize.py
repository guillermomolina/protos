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


from pathlib import Path
import hashlib


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def render_template(template, primitive, bindings):

    active = None
    output = []

    for line in template.splitlines(keepends=True):

        marker = line.rstrip("\n")

        if marker == "@@ONLY_NUMERIC@@":

            assert active is None
            active = "numeric"

        elif marker == "@@ONLY_PRIMITIVE@@":

            assert active is None
            active = "primitive"

        elif marker == "@@END_VARIANT@@":

            assert active is not None
            active = None

        elif (
            active is None
            or active == "primitive" and primitive
            or active == "numeric" and not primitive
        ):

            output.append(line)

    assert active is None

    text = "".join(output)

    for name, value in bindings.items():

        token = "@@" + name + "@@"

        assert token in text, token

        text = text.replace(token, value)

    assert "@@" not in text

    return text.encode("utf-8")


def materialize_sources(fixture, destination, manifest):

    source_dir = fixture / "frameprobe"
    template_dir = source_dir / "templates"

    consolidation = manifest["source_consolidation"]

    expected = {
        entry["name"]: entry["versioned_sha256"]
        for entry in manifest["sources"]
    }

    templates = consolidation["templates"]
    generated = consolidation["generated"]
    standalone = consolidation["standalone"]

    assert set(expected) == set(generated) | set(standalone)
    assert not set(generated).intersection(standalone)

    assert set(standalone) == {
        path.name for path in source_dir.glob("*.java")
    }

    assert set(templates) == {
        path.name for path in template_dir.glob("*.java.in")
    }

    template_contents = {}

    for name, expected_hash in templates.items():

        data = (template_dir / name).read_bytes()

        assert sha256(data) == expected_hash, name

        template_contents[name] = data.decode("utf-8")

    rendered = {}

    for name in standalone:

        rendered[name] = (source_dir / name).read_bytes()

    for name, variant in generated.items():

        rendered[name] = render_template(
            template_contents[variant["template"]],
            variant["primitive"],
            variant["bindings"]
        )

    for name, data in rendered.items():

        assert sha256(data) == expected[name], (
            "Generated source differs from historical source",
            name
        )

    destination.mkdir(parents=True, exist_ok=False)

    for name, data in sorted(rendered.items()):

        (destination / name).write_bytes(data)

    print(
        "MATERIALIZED_SOURCE_HASHES_VERIFIED="
        + str(len(rendered)),
        flush=True
    )

    return destination
