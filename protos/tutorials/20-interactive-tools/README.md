# 20 — Interactive tools

This lesson shows interactive terminal programs that hold only the authority
they were explicitly given.

## 1. Forced redraw with an explicitly authorized Screen

[`01-forced-redraw.protos`](01-forced-redraw.protos) acquires the controlling
terminal through `std:terminal/screen`. The Screen needs the host-authorized
`ncursesw` and `libc` libraries, granted on the command line with
`--allow-library`; on the portable JVM distribution the official foreign
provider is also loaded with `--foreign-provider-path`. Without them the
acquisition fails; nothing falls back to plain output.

- `screen.present()` publishes the pending logical image; the contract does
  not promise a particular amount of physical output.
- `screen.present(forceRedraw: true)` republishes the complete unchanged
  pending image. Use it after something outside the program, such as a
  diagnostic written by another component, disturbed the terminal. It never
  changes the pending cells, their styles, the geometry or the queued input.
- `ensure` closes the Screen on every path, so the terminal is restored even
  when the program fails.

This program needs a real terminal and is not run by the standalone CLI
learning-material suite.

## 2. The interactive Test Tool

`protos test --tui` presents a Test Tool run on the controlling terminal. The
sample project in
[`protos/examples/test-tool-tui/`](../../examples/test-tool-tui/README.md)
has one passing and one failing source:

```text
cd protos/examples/test-tool-tui

# Already built Native distribution
/path/to/native-distribution/bin/protos test --tui --project . --group default

# Portable JVM distribution
protos --foreign-provider-path /path/to/official-ffm.jar test --tui --project . --group default
```

- `--tui` must be the first argument after `test`; it cannot be combined with
  `--list-cases`.
- The live view is read-only: counts of PASS, FAIL and INFRA Cases and a
  bounded list of running Cases.
- After the run, the failure view lists unsuccessful Cases in logical order.
  It shows human-readable Case selectors and logical source paths, with corpus
  identity for additional context where space permits. The selected failure
  has reverse video as well as a `>` marker.
  Enter inspects one; up/down scroll its escaped captured output; Escape or
  Backspace returns; `q` dismisses.
- A completely successful run (`--group passing`) closes automatically.
- Ctrl+C during the run or in the failure view requests cooperative
  cancellation of the Tool's run. Its ordinary cleanup restores the terminal,
  already started Cases are allowed to finish, and the exit status is 130.
  Only cooperative unwinding is covered: code that never suspends is not
  stopped immediately, and a process killed outright cannot restore the
  terminal.
- The usual summary is written after the Screen closes. The Test Tool's own
  native libraries and Timing are not inherited by the Cases; a Case gets
  Timing only through its own `--allow-timing` grant.

PASS requests green, FAIL red and INFRA yellow; color is supplementary, and
monochrome terminals remain usable. Details show the logical source path on
its own row and a diagnostic only when one exists. Captured bytes remain
escaped, with cyan stdout and red stderr headings; captured content uses the
default foreground. For example:

```text
FAIL reports a deliberate failure
tests/FailingTest.protos
corpus: project/corpus/test-tool-tui-example
(up/down: scroll, escape: back, q: quit)
[stdout]
computed 1 + 1 = 2\n
[stderr]
\x1b[31mexpected 3\x1b[0m\n
```

Opaque CaseRefs remain the internal identities and keep their existing spelling
in machine-readable and captured-output protocols. The displayed names and
source identities come directly from the authoritative CasePlan.

The checkout's `bin/protos` launcher selects the JVM path unless a Native
distribution payload is present in the appropriate installation layout. To use
an already built Native distribution, select its launcher explicitly as above.
On JVM, the official FFM provider must still be loaded explicitly.
