# Try Protos

The recommended first-run method on supported Linux is the **version-independent
Native Image installer**. It finds a compatible published Native prerelease,
verifies the official distribution, and activates Protos in your home directory.
It does not require Java, GraalVM, Maven, root access, or a source checkout.

The Dev Container remains the preconfigured editor/debugging path. The portable
JVM release is a separate distribution for users who need Java embedding or
dynamically loaded external Java providers; the same installer installs it only
when you [ask for it explicitly](#option-3-portable-posixjvm-distribution).

## Published releases

Protos publishes prereleases on its [GitHub Releases page](https://github.com/protoslang/protos/releases).
The installer uses the published release list, not the GitHub `releases/latest`
shortcut (which excludes prereleases), and does not hard-code a Protos version.
For a supported host it selects the newest compatible Native release by numeric
version, then checks the release's `RELEASE_MANIFEST.txt`, adjacent SHA-256,
archive contents, source identity, and Native runtime contract before activation.
An explicitly requested version never falls back to another version.

Published releases continue to have a Native ZIP and a separate portable JVM
ZIP, each with an adjacent `.sha256` file, plus the official release manifest.
The development `pom.xml` version is not a published release identifier.

## Option 1: Linux Native installer (recommended)

### Supported target and requirements

The current Native target is **Linux x86_64 with dynamic glibc**, with a
published baseline of **glibc 2.39 or newer**. Each release manifest determines
its precise minimum; the installer can select an older published Native release
if a newer one requires a newer glibc. There is no claim of Native support for
macOS, Windows, AArch64, musl, or older glibc without published evidence.

The host needs common command-line tools including `sh`, `curl`, `awk`, `unzip`,
`sha256sum`, and `flock`. Missing commands or an unsupported runtime cause an
actionable error. The installer never upgrades glibc, installs system packages,
or modifies shell startup files automatically.

### One-command install or update

Run the stable installer URL on the supported host:

```sh
curl -fsSL https://raw.githubusercontent.com/protoslang/protos/main/dist/install.sh | sh
"$HOME/.local/bin/protos" --version
"$HOME/.local/bin/protos" -e 'print("Hello, Protos!")'
```

Re-running the first command checks for a newer eligible Native release. It
does not silently downgrade an active installation. The whole verified Native
tree, including its Standard Library, tools, and tests, stays together under a
versioned directory, and a small managed command runs that tree's own launcher.
No Java/JAR is installed.

### Installation prefix and layout

| Case | Prefix |
|---|---|
| Ordinary user, no `--prefix` | `$HOME/.local` |
| Effective UID 0 (root), no `--prefix` | `/usr/local` |
| Any user with `--prefix PATH` | `PATH` (absolute) |

Under the selected prefix:

- `<prefix>/bin/protos` is the managed command;
- `<prefix>/share/protos/versions/<tag>/` holds each installed Native tree;
- `<prefix>/share/protos/` holds the installer marker and lock.

The managed command contains the absolute path of its versioned tree. It does
not read `HOME`, keeps the caller's working directory, and passes all
arguments unchanged. `--prefix` must be absolute and must not be `/`, contain
`..`, `.`, empty components, a newline, or symbolic links in the prefix or
managed directories. Every lifecycle command accepts `--prefix`; without it, the
same UID-based default applies.

### Administrative installation

Run the installer as root (for example, from a root shell) to install under
`/usr/local`; the installer never invokes `sudo` itself:

```sh
sh protos-install.sh                       # as root: /usr/local
/usr/local/bin/protos --version            # as any ordinary user
```

The installed tree is readable and executable by everyone and writable only by
its owner. As root, the installer refuses managed paths that are not owned by
root or are group/world writable, so a tree prepared by another user cannot be
adopted. An ordinary user's `$HOME/.local` installation and an administrative
`/usr/local` installation are independent; neither modifies the other.

If the installer reports that `<prefix>/bin` (for example `~/.local/bin`) is
not on your shell `PATH`, you can use the absolute command shown above or update your current shell manually:

```sh
export PATH="$HOME/.local/bin:$PATH"
protos --version
```

### Inspect before running

Piping a remotely downloaded script directly into `sh` requires trusting its
current contents. To examine it first, download it as a file, review it, and
use the same downloaded bytes for every subsequent action:

```sh
curl -fsSLo protos-install.sh https://raw.githubusercontent.com/protoslang/protos/main/dist/install.sh
less protos-install.sh
sh protos-install.sh --list-releases
sh protos-install.sh --inspect
sh protos-install.sh --inspect --prefix "$HOME/opt/protos"
sh protos-install.sh --verify-download
sh protos-install.sh
```

`--inspect` selects the release and reports its platform/runtime identity
without installing it, together with the prefix, versions directory, and
command path that installation would use. `--verify-download` additionally downloads and checks
the Native checksum and ZIP without activating anything. Neither command
requires Java or Maven.

### Pin, list, roll back, remove, and uninstall

To choose a specific **published numeric** tag, assign it to `TAG` (for example,
`TAG=v0.3.398`) before using these commands. `--rollback` and
`--remove-version` take the version exactly as `--list-installed` shows it:

```sh
sh protos-install.sh --tag "$TAG"
sh protos-install.sh --list-installed
sh protos-install.sh --rollback --tag "$TAG"
sh protos-install.sh --remove-version --tag "$TAG"
sh protos-install.sh --uninstall
```

- `--tag` installs only that published version (Native by default) and rejects an
  unsupported host or invalid release.
- `--list-installed` prints `INSTALLED_VERSION=<tag> STATUS=active|inactive`
  for each retained tree. It fails without output if the versions directory
  contains an unrecognized entry.
- `--rollback` operates offline and activates only a previously installed
  Native tree with a valid identity that passes `--version` and `-e` smokes.
  Use it to switch between retained releases and SNAPSHOTs.
- `--remove-version` operates offline and deletes one **inactive** retained
  version. It refuses the active version, malformed tags, symbolic links, and
  any tree whose identity, `SHA256SUMS` inventory, or file contents do not match
  exactly; a refused tree is left untouched.
- `--uninstall` deactivates and removes the installer-managed `protos` command
  but **retains versioned trees** for recovery with `--rollback`; it does not
  purge them or remove unrelated user files.

An existing command not owned by this installer is never replaced or removed.
All lifecycle commands accept `--prefix PATH` and act only on that prefix.

### Install a locally built Native SNAPSHOT

A locally built `protos-X.Y.Z-SNAPSHOT-native-linux-x86_64.zip`, with its
adjacent `.zip.sha256` file, can be inspected or installed fully offline:

```sh
ZIP=/absolute/path/protos-X.Y.Z-SNAPSHOT-native-linux-x86_64.zip
sh protos-install.sh --inspect --local-native "$ZIP"
sh protos-install.sh --local-native "$ZIP"
```

The path must be absolute. The installer checks the adjacent checksum, the
archive layout, every internal `SHA256SUMS` entry with exact file coverage,
the development identity (`artifact_kind=development-native-distribution`,
`public_release=false`, matching `implementation_version`, valid
`source_revision` and `source_dirty`), the Native runtime identity, Linux
x86_64, and the host glibc. It never contacts GitHub. A SNAPSHOT is installed
as `v<version>-SNAPSHOT+<id>`, where `<id>` is derived from the archive's
verified content inventory, and is never treated as a published release.
Development builds share one SNAPSHOT version during a release cycle, so
different builds of that version install side by side; reinstalling an
identical build reuses its existing tree.

While a SNAPSHOT is active, the normal update command refuses to replace it.
Switch channels explicitly with `--rollback --tag <tag>` (or `--uninstall`
followed by a normal install). An installed SNAPSHOT tree that no longer
matches its recorded inventory is never reused or overwritten; the
installation fails without changing that tree or the command.

### Recovery after a failure

A new version is extracted into a private staging directory, checked, smoke
tested, and then published; the managed command is replaced atomically only
at the end. If any earlier step fails, the previously active version keeps
working. Installations and lifecycle commands hold an exclusive lock on the
prefix, so a concurrent run fails immediately instead of waiting. An
interrupted run may leave a `versions/.staging-<tag>-<pid>` directory; it is
ignored and never deleted automatically, because its ownership is not proven.
Inspect it and remove it manually if it is yours. An existing installed version
whose identity differs from the archive is never overwritten.

### Run Protos from another directory

Create `hello.protos` in any working directory with this content:

```protos
print("Hello, Protos!")
```

Run the file without changing to the installation directory:

```sh
"$HOME/.local/bin/protos" hello.protos
```

The same Native distribution also bundles the supported REPL, Package /
Workspace execution, Test Tool, language server, and debug adapter surfaces.

The standalone CLI supplies `print` in the initial entry context. Closures
defined there can capture that binding, but importing another SOURCE or MODULE
does not install it in that source's initializer. It is not a Core or standard
Prelude binding. Pass an output callable explicitly to imported code, as shown
in [Modules and Imports](06-modules-and-imports.md#passing-cli-output-to-an-imported-source).

### Manual Native archive alternative

You can still install without the script: select a compatible published release
on [GitHub Releases](https://github.com/protoslang/protos/releases),
download its `protos-VERSION-native-linux-x86_64.zip` and adjacent `.sha256`
asset, run `sha256sum -c` on the checksum file, extract the ZIP, and invoke the
extracted `bin/protos`. Keep the extracted tree intact: the launcher needs
its companion resources. Consult the selected release's manifest for its
exact checksum and host contract; do not reuse a checksum from another release.

### Native limitations

- Native guest code is JIT-compiled by its Truffle runtime: successful guest
  Tier-2 compilation is a required Native acceptance property. (The earlier
  interpreter-only fallback, PLAT045, is historical.)
- `--foreign-provider-path` is unavailable in Native: dynamic Java-provider
  plugins require the portable JVM release.
- Integrated FFM is available in Native without a provider JAR, using an
  explicit library authorization such as
  `--allow-library sqlite3=libsqlite3.so.0`; only its registered finite C
  signature set is supported. See the
  [FFM provider guide](interop/ffm-provider.md#native-image-integrated-provider).
- Java embedding also requires the portable JVM distribution.

The full comparison is in
[The `protos` command line](tools/cli.md#native-and-portable-jvm).

## Option 2: Protos Dev Container

Use the Dev Container when you want a ready-to-use VS Code environment with the
supported runtime, official extension, canonical examples, and debugging
support already configured.

### Prerequisites

You need:

- Git;
- Docker or another environment supported by VS Code Dev Containers;
- Visual Studio Code;
- the VS Code Dev Containers extension.

Clone the Dev Container repository:

```sh
git clone https://github.com/protoslang/protos-devcontainer.git
cd protos-devcontainer
code .
```

Open the repository in its Dev Container when prompted by VS Code.

Once the container is ready, verify the installed Protos release:

```sh
protos --version
```

The container already provides its selected Protos distribution, supported
GraalVM runtime, and the official Protos VS Code extension. You do not need to
install another Protos runtime inside the container.

### Run a canonical example

The Dev Container includes a curated snapshot of examples from its corresponding
Protos release.

For example:

```sh
protos examples/basics/slots.protos
```

That program creates and updates a slot and prints the resulting value.

Browse `examples/README.md` for the available examples covering algorithms,
basics, closures, collections, concurrency, control flow, objects, and paths.

The examples bundled in the Dev Container are a convenience snapshot. Their
canonical source remains the main Protos repository.

### Write and debug your own program

You can create your own `.protos` files directly in the Dev Container workspace
and run them with the `protos` command.

For example, create `hello.protos` with:

```protos
print("Hello, Protos!")
```

and run:

```sh
protos hello.protos
```

A program you run this way is trusted: it can read and write in the current
directory, use the network and launch other programs. To run it with fewer
permissions, for example none with `protos --restricted hello.protos`, see
[Permissions of a local program](tools/cli.md#permissions-of-a-local-program).

Open a `.protos` file in VS Code and use the Protos debugging support provided
by the official extension.

## Option 3: Portable POSIX/JVM distribution

The separately published portable ZIP (`protos-VERSION-posix-jvm.zip`) is for
the optimizing GraalVM runtime, Java embedding, and supported external foreign
providers. It is **not self-contained**: it needs an exact external GraalVM/JDK.
The installer selects it only with `--portable` and **never** as a fallback for
an unsupported Native host.

### Install with the official script

Download and review `protos-install.sh` as shown in
[Inspect before running](#inspect-before-running). Then see which Java
distribution the release requires, make it available, and install:

```sh
sh protos-install.sh --inspect --portable     # see JAVA_DISTRIBUTION
export JAVA_HOME=/path/to/that/graalvm
sh protos-install.sh --portable
```

The installer never downloads or installs Java. After verifying the archive and
every file in it, it runs the distribution's own launcher, which accepts only
the exact supported runtime. If that check fails, nothing is activated and the
previous version keeps working. The installer ignores
`PROTOS_ALLOW_UNSUPPORTED_RUNTIME`. The installed `protos` command also needs
that Java each time it runs.

The installer runs on Linux. Portable installation does not apply the Native
glibc or architecture requirements; this is not a claim that every such
platform has been tested.

Native and Portable versions share one prefix and one `protos` command. A
Portable version is listed with a `-jvm` suffix, such as `v0.4.317-jvm`, so both
flavors of the same release can be installed side by side:

| Active | Command | Result |
|---|---|---|
| Native | `sh protos-install.sh --portable` | Installs and switches to Portable |
| Portable | `sh protos-install.sh --portable` | Checks for a Portable update |
| Portable | `sh protos-install.sh --native` | Installs and switches to Native |
| Portable | `sh protos-install.sh` | Refused: choose `--portable` or `--native` |

Switching never downgrades. To return to a retained version, use its listed
name, for example `--rollback --tag v0.4.317-jvm`. Do not combine
`--native` or `--portable` with `--rollback`, `--remove-version`,
`--list-installed`, or `--uninstall`.

### Install manually

Select the desired release on [GitHub Releases](https://github.com/protoslang/protos/releases).
Download its portable ZIP and adjacent `.sha256` file, verify the digest with
`sha256sum -c`, extract the ZIP, and retain the distribution layout. Obtain the
exact required GraalVM/JDK identity from that release's manifest and extracted
`RUNTIME.txt`; do not assume any generic Java 21+ or arbitrary JVM works.
New DIST022/PLAT073-C portable artifacts additionally declare
`java_bytecode_release=25` (Java classfile major 69). They require the
selected exact GraalVM Community 25.6.5.1 / JDK 25.0.5.1, not a
Java 21 runtime or an arbitrary Java 25 implementation. Check older
published artifacts against their own manifests, not this new baseline.

The portable launcher uses `$PROTOS_JAVA` when present, otherwise
`$JAVA_HOME/bin/java`, otherwise `java` on `PATH`. Configure the supported
release-specific GraalVM before invoking the extracted `bin/protos`.

The portable distribution keeps the guest JIT where supported and is the
appropriate artifact for [Java embedding](embedding/java.md) and
[external foreign providers](interop/custom-provider.md).

For ordinary first use on the declared Native target, prefer Option 1: it
does not require external JVM provisioning.

## Where to go next

Once the first program runs:

- read the [Protos Programming Guide](README.md);
- use [The `protos` command line](tools/cli.md) for `run`, `format`, `lint`,
  `debug`, and exit codes, and the [Test Tool](tools/test-tool.md) for
  `protos test`;
- browse the [Standard Library guides](library/README.md);
- read [Process, I/O, Filesystems, and Authority](11-process-io-filesystems-and-authority.md#what-each-launcher-grants)
  to see why a standalone program has no default Filesystem or Network;
- embed Protos from Java with the [embedding guide](embedding/java.md)
  (portable JVM only);
- explore the canonical [tutorials](../../protos/tutorials/README.md);
- explore the task-oriented [examples](../../protos/examples/README.md);
- use the
  [Protos Dev Container](https://github.com/protoslang/protos-devcontainer)
  for a preconfigured editor/runtime environment;
- use the
  [official Protos VS Code extension](https://github.com/protoslang/protos-vscode-extension)
  for language and debugging integration.

The normative language specification remains under [`../../spec/`](../../spec/).
This guide explains how to get started with the published implementation; it
does not redefine Protos language semantics.
