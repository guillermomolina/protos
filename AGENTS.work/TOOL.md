# Protos tool and official application work

These instructions apply to `TOOLxxx`.

Investigation contract: the tool's policy surface plus the governing
specification sections for capabilities the tool consumes. Tool-local
subsystems must reuse established Protos facilities per `protos/AGENTS.md`.

Apply the shared implementation discipline in `AGENTS.work/IMPLEMENTATION.md`
for validation, versioning, changelog, and publication.

## Tool and official application work

Official toolchain-bundled developer tools and independently maintained
official standalone applications use the `TOOLxxx` family once promoted from
exploratory architecture to tracked implementation work.

`TOOLxxx` tracks the lifecycle and policy surface of the tool or application
itself. It is independent of command spelling, repository placement and
distribution lifecycle.

The initial assignments are:

- `TOOL001` — Package Tool;
- `TOOL002` — Test Tool.

Future official bundled tools such as benchmark, formatter, linter,
documentation, coverage, or profiling tools should allocate the next unused
`TOOLxxx` identifier when they become concrete tracked work. Do not create a new
project-work family solely because a tool has a distinct public command or
an independent distribution.

Keep the following boundaries explicit:

- `CLIxxx` owns independently meaningful driver, terminal, REPL, command
  selection/dispatch, and general command-line UX mechanics. A bundled tool does
  not become `CLIxxx` work merely because users reach it through `protos`.
- `TOOLxxx` owns bundled-tool and official standalone application policy,
  lifecycle and tool-specific orchestration, implemented primarily as
  ordinary Protos code where the selected architecture permits it.
- Bundled Tools retain their exact toolchain acquisition and authority
  boundaries.
- Official standalone applications use ordinary public Protos facilities,
  without privileged bootstrap, private runtime access or implicit authority.
  Missing reusable capabilities belong to their upstream implementation owners.
- `PERFxxx` owns performance engineering of the Protos project itself. A future
  user-facing benchmark or profiling tool is still `TOOLxxx`; `PERFxxx` may use
  such a tool as evidence without becoming that tool.
- `LIBxxx` owns distributable Standard Library API. Bundled tool implementation
  modules are not Standard Library merely because they ship with the toolchain.
- a future third-party plugin/extension mechanism is a separate design problem;
  official bundled tools are not plugins by default.

`TOOL001` was introduced after Package Tool implementation had already begun;
the TOOL001 project record maps the historical slice names into the canonical
current lifecycle without rewriting commits, changelog entries, or prior
evidence.

When promoting a new bundled tool or official standalone application,
create/use the `TOOLxxx` GitHub Issue for
live coordination and record the parent plus any durable formalized slices in an
owning repository project record. Exploratory tool architecture alone does not
reserve an identifier.
