# Public MODULE pricing service

A simple reusable quote operation (`Prices.quote(40) == 42`) using a MODULE
initializer with a private lexical discount and a private SOURCE rules file.
Only `this.quote` and `this.separateContexts` become the MODULE's public own
slots. Consumers import `self:Prices` and cannot read `Prices.privateMargin`.

From **this directory** with the current source-HEAD toolchain:

```sh
/path/to/protos/bin/protos package manifest
/path/to/protos/bin/protos run Main
```

Expected output: `price=42`. For the expected negative case:

```sh
/path/to/protos/bin/protos run CheckPrivate
```

This must return a nonzero status because a MODULE private initializer binding
is absent from the public module object. Do not run `Main/module.protos` with
the standalone file launcher: it is a package MODULE entry, not a SOURCE entry.

`package.toml` is the only accepted manifest filename and the matching
`protos.lock` is checked in. The current CLI does not generate locks or install
packages. The original [direct-file example](../direct-file-import/main.protos)
is the comparison case: its `.protos` import yields a complete SOURCE context.

## Testing the package

The same project is also a complete external-project example for the bundled
Test Tool. Its `tests.toml` registers test SOURCE files; the existing
`package.toml` and `protos.lock` are used unchanged, so testing needs no new
manifest, lock or dependency download.

| Group | Sources | What they show | Grant |
|---|---|---|---|
| `default` | [`tests/PricingTest.protos`](tests/PricingTest.protos), [`tests/OutputTest.protos`](tests/OutputTest.protos) | `self:Prices` imports, several Tests per SOURCE, the Case `environment`, captured stdout and stderr | none |
| `fixtures` | [`tests/FixtureTest.protos`](tests/FixtureTest.protos) | Reading [`tests/fixtures/prices.csv`](tests/fixtures/prices.csv) through a read-only Filesystem, metadata, `null` for an absent entry, rejected writes, `std:csv/csv` | `--fixtures tests/fixtures` |
| `timing` | [`tests/TimingTest.protos`](tests/TimingTest.protos) | Monotonic samples | `--allow-timing` |
| `network` | [`tests/NetworkTest.protos`](tests/NetworkTest.protos) | A loopback TCP exchange on an automatically allocated port | `--allow-network` |
| `resolver` | [`tests/ResolverTest.protos`](tests/ResolverTest.protos) | Resolving the host-local name `localhost` | `--allow-resolver` |

Run these from **this directory** with a toolchain built from current source
(`protos` below stands for `/path/to/protos/bin/protos`; the external-project
options are newer than the published releases):

```sh
protos test --project .
protos test --project . --list-cases
protos test --project . --file tests/PricingTest.protos
protos test --project . --jobs 2
protos test --project . --show-output
protos test --project . --group fixtures --fixtures tests/fixtures
protos test --project . --group timing --allow-timing
protos test --project . --group network --allow-network
protos test --project . --group resolver --allow-resolver
```

- **Explicit project selection.** `--project .` names this directory; the Test
  Tool never searches parent directories or falls back to another corpus. The
  package is prepared like `protos run`: the manifest and lock are validated
  and only already available local dependency materializations are used
  (this package has none). Nothing is installed or resolved anew.
- **Groups.** Without `--group` the `default` group runs. Each named group is
  selected separately; sources of other groups are validated as registrations
  but their declarations are not evaluated.
- **Discovery and execution.** Each selected SOURCE is first evaluated once,
  without any authority, to read its `tests` Array; no Test body runs then.
  Each Test then runs as its own Case in a fresh Process with fresh module
  state, receiving an `environment` object.
- **Progress.** Cases are reported in one group per source, labelled
  `root/default/tests/PricingTest.protos` and so on, each with its own total;
  a final line sums all Cases.
- **Selection and listing.** `--file` selects exactly the Cases of one
  registered source of the selected group. `--list-cases` prints the CaseRefs
  without running anything; pass one to `--case CASE_REF` to run a single Case.
- **Captured output.** Each Case has private captured streams. `--show-output`
  prints them after the run, marked line by line, for passing Cases too.
- **Independent grants.** `--fixtures`, `--allow-timing`, `--allow-network` and
  `--allow-resolver` each add one slot to the Case environment and imply no
  other. They are Test Tool options after `test`, not application permissions,
  and the Test Tool Process itself gains nothing. The Tests check that the
  slots they do not need are absent, so run each group with the command shown.
- **Read-only fixtures.** `--fixtures tests/fixtures` gives every Case its own
  read-only Filesystem rooted at that directory, released when the Case ends.
  Contents are read live; all mutations fail.

Expected results: the `default` group reports 5 passed Cases (4 in
`PricingTest.protos`, 1 in `OutputTest.protos`); `--list-cases` lists those 5
CaseRefs; `--file tests/PricingTest.protos` runs 4. The `fixtures` group
passes 4 Cases, and the `timing`, `network` and `resolver` groups pass 2 each.
`--show-output` additionally prints the line `quote for 40 is 42` on the
captured stdout and a diagnostic line on the captured stderr. The resolver
group depends on the host resolving `localhost`; the network group uses only
loopback. Every successful run exits with status 0.

See [Testing an external project](../../../../docs/guide/tools/test-tool.md#testing-an-external-project)
for the complete contract.
