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
- The live dashboard shows counters, exact progress, elapsed and running/recent
  Cases. `p` pauses admission, `r` resumes, `s` requests Stop, and `i` inspects
  available failures. Pause drains admitted work; it never suspends Cases.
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

PASS, FAIL and INFRA use green, red and yellow tones; color is supplementary,
and monochrome terminals remain usable. The Tool opens its Screen with the
extended color plan of the modern widgets plus its own classification colors,
so 256-color and direct-color terminals show the extended palette while 8- and
16-color terminals approximate it; no `TERM` setting is involved. Details show the logical source path on
its own row and a diagnostic only when one exists. Captured bytes remain
escaped, with cyan stdout and red stderr headings; captured content uses the
default foreground. For example:

```text
FAIL reports a deliberate failure
tests/FailingTest.protos
corpus: project/corpus/test-tool-tui-example
(up/down: rows, left/right: blocks/streams, v: mode)
[stdout readable 0..19]
computed 1 + 1 = 2
```

Opaque CaseRefs remain the internal identities and keep their existing spelling
in machine-readable and captured-output protocols. The displayed names and
source identities come directly from the authoritative CasePlan.

The checkout's `bin/protos` launcher selects the JVM path unless a Native
distribution payload is present in the appropriate installation layout. To use
an already built Native distribution, select its launcher explicitly as above.
On JVM, the official FFM provider must still be loaded explicitly.

Pause states are PAUSING (draining) and PAUSED; Stop is STOPPING then STOPPED.
Partial summaries show selected, completed, PASS, FAIL, INFRA and not-run;
unadmitted Cases have no synthetic result. Stop exits 130, or 3 with INFRA.
Without FAIL/INFRA the final frame closes automatically, including after Stop.
Elapsed freezes at the runner barrier. The independent 30-second watchdog stays
active while admitted work drains and disarms when no Case is in flight.

Raw preserves reversible octet escapes including `\n`; Readable shows LF as
physical row breaks. Headers distinguish missing from empty capture, offsets and
continuation. Resize and mode changes retain the selected byte. Captured ANSI
remains escaped. See the [Test Tool guide](../../../docs/guide/tools/test-tool.md#interactive-presentation---tui)
for the exact controls, authority boundary and intentional limitations.

Stop requires a prompt that has actually been published: `s` only requests it,
`y` or the explicit Yes button confirms, and `n`/Escape reject. A prompt that
cannot fit after resize is cancelled. Tab and Enter/Space route to visible
controls; `r` remains available when a paused dashboard is minimal or during
live inspection. During live inspection `q` returns to the dashboard. Up/Down select or scroll, Enter opens
detail, Escape/Backspace return, `v` changes mode and Left/Right change blocks,
then streams. Cases continue while confirmation or inspection is open.

The layout is chosen each frame from `presentationOn(...).measure()` minima,
the same technique available to your own tools:

```protos
for(candidate in Array(wide, compact)) {
    extent: candidate.measure()
    // measure() never writes; only draw's Boolean establishes placement.
    if((extent.minimumWidth <= columns) && (extent.minimumHeight + reserved <= rows)) { ... }
}
```

A complete Stop confirmation is reserved before the header, then one-row or
two-row controls, then the largest fitting header (wide, compact or a one-line
status). Running and Recent failures receive only the remaining rows and show
truthful empty states. Adjacent references of the identical source association
show their path and corpus once.
