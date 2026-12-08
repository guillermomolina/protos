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

# TOOL017 installed-toolchain acceptance of external project testing.
#
# Usage: sh dist/smoke/smoke_project_test_tool.sh ARCHIVE
#
# ARCHIVE is a portable JVM distribution (protos-*-posix-jvm.zip) or a Native
# distribution (protos-*-native-*.zip). The archive is extracted outside the
# checkout and an ordinary external project is created in a separate temporary
# directory from the repository fixtures; the extracted launcher is then driven
# through the same public command contract for both toolchains. The checkout's
# bin/protos is never used.

set -eu

fail() {
    echo "TOOL017 PROJECT TEST TOOL SMOKE ERROR: $*" >&2
    exit 1
}

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)

archive=${1:-}
[ -n "$archive" ] || fail "usage: smoke_project_test_tool.sh ARCHIVE"
case "$archive" in
    /*) ;;
    *) archive=$ROOT/$archive ;;
esac
[ -f "$archive" ] || fail "archive does not exist: $archive"

workspace_case=$ROOT/protos/tests/package-tool/execution-plan/cases/workspace
project_fixture=$ROOT/src/test/resources/tool017-external-project
[ -d "$workspace_case" ] || fail "workspace package fixture is missing"
[ -d "$project_fixture" ] || fail "external project fixture is missing"

tmp=$(mktemp -d "${TMPDIR:-/tmp}/protos-tool017.XXXXXX")
trap 'rm -rf "$tmp"' EXIT HUP INT TERM

toolchain_parent=$tmp/toolchain
project=$tmp/project
outside=$tmp/outside
mkdir -p "$toolchain_parent" "$project" "$outside"
unzip -q "$archive" -d "$toolchain_parent"

set -- "$toolchain_parent"/*
[ "$#" -eq 1 ] || fail "archive must extract exactly one top-level entry"
toolchain=$1
[ -d "$toolchain" ] || fail "archive top-level entry is not a directory"

repo_real=$(CDPATH= cd -- "$ROOT" && pwd -P)
toolchain_real=$(CDPATH= cd -- "$toolchain" && pwd -P)
project_real=$(CDPATH= cd -- "$project" && pwd -P)
case "$toolchain_real/" in "$repo_real"/*) fail "extracted toolchain is inside repository checkout" ;; esac
case "$project_real/" in "$repo_real"/*) fail "project is inside repository checkout" ;; esac
case "$project_real/" in "$toolchain_real"/*) fail "project is nested inside extracted toolchain" ;; esac

launcher=$toolchain/bin/protos
[ -x "$launcher" ] || fail "extracted bin/protos is missing or not executable"

# A JVM distribution on a host outside its selected runtime contract uses the
# same disposable-copy optimizer isolation as the bundled Test Tool smoke.
runtime_meta=$toolchain/RUNTIME.txt
if [ -f "$runtime_meta" ] && [ -d "$toolchain/lib/runtime" ]; then
    expected_feature=$(sed -n 's/^java_feature=//p' "$runtime_meta")
    expected_vendor=$(sed -n 's/^java_vendor_contains=//p' "$runtime_meta")
    if [ -n "${PROTOS_JAVA:-}" ]; then
        java_bin=$PROTOS_JAVA
    elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
        java_bin=$JAVA_HOME/bin/java
    else
        java_bin=java
    fi
    runtime_properties=$("$java_bin" -XshowSettings:properties -version 2>&1) ||
        fail "cannot inspect validation Java runtime"
    actual_feature=$(printf '%s\n' "$runtime_properties" |
        sed -n 's/^[[:space:]]*java\.specification\.version = //p' | head -n 1)
    runtime_matches=1
    [ "$actual_feature" = "$expected_feature" ] || runtime_matches=0
    printf '%s\n' "$runtime_properties" | grep -Fqi "$expected_vendor" || runtime_matches=0
    if [ "$runtime_matches" -eq 0 ]; then
        export PROTOS_ALLOW_UNSUPPORTED_RUNTIME=1
        mv "$toolchain/lib/runtime" "$toolchain/lib/runtime.tool017-disabled"
        mkdir "$toolchain/lib/runtime"
    fi
fi

cp -R "$workspace_case"/. "$project"/
cp -R "$project_fixture"/. "$project"/

stdout_file=$tmp/test.stdout
stderr_file=$tmp/test.stderr

# run DIRECTORY EXPECTED_EXIT ARGUMENTS...
run() {
    directory=$1
    expected=$2
    shift 2
    if (cd "$directory" && "$launcher" test "$@") >"$stdout_file" 2>"$stderr_file"; then
        rc=0
    else
        rc=$?
    fi
    if [ "$rc" -ne "$expected" ]; then
        echo "--- command: protos test $* (exit=$rc, expected=$expected) ---" >&2
        echo "--- stdout ---" >&2
        cat "$stdout_file" >&2 || true
        echo "--- stderr ---" >&2
        cat "$stderr_file" >&2 || true
        fail "unexpected Test Tool exit"
    fi
}

require_stdout() {
    grep -F -- "$1" "$stdout_file" >/dev/null || fail "stdout lacks: $1"
}

require_stderr() {
    grep -F -- "$1" "$stderr_file" >/dev/null || fail "stderr lacks: $1"
}

# Listing from inside the project with a relative root; no execution.
run "$project" 0 --project . --list-cases
require_stdout '{"schema":"protos.test.cases/v1"'
if grep -F 'Protos test tool bootstrap' "$stdout_file" >/dev/null; then
    fail "listing executed Cases"
fi

# Default group from outside the project with an absolute root.
run "$outside" 0 --project "$project" --jobs 4
require_stderr '17 passed, 0 failed'
# Progress is presented per registered SOURCE, qualified by package and group.
require_stderr '[root/default/tests/MathTest.protos] 0/4'
require_stderr '[root/default/tests/render/RenderTest.protos] 0/2'
require_stderr '[root/default/tests/MathTest.protos] 4/4 passed'
require_stderr '[root/default/tests/render/RenderTest.protos] 2/2 passed'

# Invocation-relative focal selector.
run "$project" 0 --project . --file tests/MathTest.protos
require_stderr '4 passed, 0 failed'
require_stderr '[root/default/tests/MathTest.protos] 0/4'
require_stderr '[root/default/tests/MathTest.protos] 4/4 passed'

# Deterministic shards: the listed references of every shard form a complete
# disjoint partition of the unsharded listing, and repeated listings agree.
refs() {
    grep -o '"ref":"v1\.[0-9a-f]*"' "$stdout_file" | sort
}
run "$project" 0 --project . --list-cases
refs >"$tmp/all.refs"
[ -s "$tmp/all.refs" ] || fail "unsharded listing has no references"
: >"$tmp/union.refs"
shard=1
while [ "$shard" -le 3 ]; do
    run "$project" 0 --project . --shard-count 3 --shard-run "$shard" --list-cases
    refs >"$tmp/shard-$shard.refs"
    run "$project" 0 --project . --shard-count 3 --shard-run "$shard" --list-cases
    refs | cmp -s - "$tmp/shard-$shard.refs" || fail "shard $shard listing is not deterministic"
    cat "$tmp/shard-$shard.refs" >>"$tmp/union.refs"
    run "$project" 0 --project . --shard-count 3 --shard-run "$shard"
    shard=$((shard + 1))
done
sort "$tmp/union.refs" >"$tmp/union.sorted"
cmp -s "$tmp/union.sorted" "$tmp/all.refs" || fail "shards are not a complete partition"
[ -z "$(uniq -d "$tmp/union.sorted")" ] || fail "shards overlap"

# Explicit grants.
run "$project" 0 --project . --group timing --allow-timing
run "$project" 1 --project . --group timing

# Explicit Network and Resolver Case grants: real loopback TCP on automatic
# ports and resolution of the host-controlled local name, sequentially and with
# parallel Cases; each grant is independent and absent without its option.
run "$project" 0 --project . --group network --allow-network
run "$project" 0 --project . --group network --allow-network --jobs 4
run "$project" 1 --project . --group network
run "$project" 1 --project . --group network --allow-resolver
run "$project" 0 --project . --group resolver --allow-resolver
run "$project" 1 --project . --group resolver --allow-network
run "$project" 0 --project . --group network-resolver --allow-network --allow-resolver
run "$project" 0 --project . --group network-resolver --allow-resolver --allow-network --jobs 4
run "$project" 1 --project . --group network-failing --allow-network --allow-resolver
require_stderr '1 passed, 1 failed'
run "$project" 0 --project . --group authority --show-output --allow-network --allow-resolver
require_stdout '| body 0011\n'
require_stdout '| network 1\n'
require_stdout '| resolver 1\n'
run "$project" 0 --project . --group authority --show-output
require_stdout '| body 0000\n'
run "$project" 0 --project . --list-cases --allow-network --allow-resolver
if grep -F 'Protos test tool bootstrap' "$stdout_file" >/dev/null; then
    fail "granted listing executed Cases"
fi
run "$project" 1 --allow-network --list-cases
run "$project" 1 --project . --allow-network=yes
run "$project" 1 --project . --allow-resolver --allow-resolver

# The motivating offline rendering workload.
run "$project" 0 --project . \
    --group performance \
    --allow-timing \
    --fixtures tests/fixtures \
    --show-output \
    --jobs 1
require_stdout 'markdown-parse-ns '
require_stdout 'html-render-ns '

# Guest failure classification with captured output.
run "$project" 1 --project . --group failing --show-output
require_stdout 'tool017-fail-output\n'

# Verified locked external dependency from the installed local materialization
# store. The fixture content, its protos-package-tree-v2 content identity and
# the private exact-materialization key were calculated independently with the
# integration test's framing oracle; this only prepares acceptance data inside
# the disposable extracted distribution.
distribution_root=$toolchain/protos
[ -d "$distribution_root/lib/core" ] || fail "extracted distribution has no protos/lib/core"
content_hex=34d2e3f3c84de408ef2b3657c48a646629ab41b145eb5254a860c9f1c68653aa
store_key=c3c8c7219a6d5293afd6c6e7ce302f50d950db9897d1729a28ea582179e6dc8e
materialized=$distribution_root/.package-materializations/$store_key
mkdir -p "$materialized/Api"
printf 'manifest-version = 1\n\n[package]\nid = "external-a"\nversion = "1.0.0"\n\n[exports]\nApi = "Api"\n' \
    >"$materialized/package.toml"
printf 'this.value: "external-module"\n' >"$materialized/Api/module.protos"

external_project=$tmp/external-project
mkdir -p "$external_project/tests"
printf 'manifest-version = 1\n\n[package]\nid = "root"\nversion = "1.0.0"\n\n[dependencies.reg]\nauthority = "public"\npackage = "pkg"\nversion = "1.0.0"\n' \
    >"$external_project/package.toml"
{
    printf 'lock-format 1\n'
    printf 'resolver-version 1\n'
    printf 'resolution-input protos-resolution-input-v1 sha256:6f2526d30fdc07e44c319bdb194eb0e7fafadcd61768eb36fc13917abf2fc2c5\n'
    printf '\n'
    printf 'root workspace "root"\n'
    printf 'registry-node registry "external-a" "1.0.0" locator "pkg" authority "public" content protos-package-tree-v2 sha256:%s\n' "$content_hex"
    printf 'dependency workspace "root" alias "reg" target registry "external-a" "1.0.0"\n'
} >"$external_project/protos.lock"
printf 'test-manifest-version = 1\n\n[groups]\ndefault = ["tests/ExternalTest.protos"]\n' \
    >"$external_project/tests.toml"
cat >"$external_project/tests/ExternalTest.protos" <<'PROTOS'
Assertions: import("std:test/assertions")
Test: import("std:test/test")
Api: import("dep:reg/Api")

tests: Array(
    Test("reads the verified external dependency", () => {
        Assertions.require(Api.value == "external-module")
    })
)
tests.freeze()
PROTOS

store_listing_before=$(find "$distribution_root/.package-materializations" | sort)
run "$outside" 0 --project "$external_project"
require_stderr '1 passed, 0 failed'

# Tampering with the materialized dependency is rejected; nothing is downloaded
# or installed to replace it.
printf 'this.value: "tampered"\n' >"$materialized/Api/module.protos"
run "$outside" 1 --project "$external_project"
store_listing_after=$(find "$distribution_root/.package-materializations" | sort)
[ "$store_listing_before" = "$store_listing_after" ] ||
    fail "the materialization store changed during project testing"

# Invalid project selection never falls back to the repository corpus.
run "$outside" 1 --project "$tmp/missing"
run "$project" 1 --project . --group unknown

echo "TOOL017_PROJECT_TEST_TOOL_SMOKE: PASS archive=$(basename "$archive")"
