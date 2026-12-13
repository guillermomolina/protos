# Interactive Test Tool example project

A deterministic external project for `protos test --tui`. Its `default` group
registers one source with two passing Cases and one source with one
deliberately failing Case, whose captured output contains a terminal control
sequence; its `passing` group registers a passing authority check showing that
a Case receives neither the Tool's Timing nor its terminal libraries.

These sources are ordinary external-project fixtures: they are not part of the
official repository Case corpus.

From this directory, in a real terminal:

```text
# Already built Native distribution (integrated provider)
/path/to/native-distribution/bin/protos test --tui --project . --group default

# Portable JVM distribution (explicit official provider)
protos --foreign-provider-path /path/to/official-ffm.jar test --tui --project . --group default
```

The live dashboard shows counters, progress, elapsed, running Cases and recent
failures. Press `p` to pause admission, `r` to resume, `s` to request Stop and
`i` to inspect available failures. Stop needs `y` or the explicit Yes button
after its prompt is visibly published; `n`/Escape reject, and resize invalidates
the prompt. Already admitted Cases drain normally. Stop cannot be resumed.

The dashboard adapts to the terminal size from measured widget minima. A
pending Stop confirmation is reserved first with its complete message and both
Yes and No; if it cannot be shown completely it is cancelled, and `y` has no
effect. Otherwise the four controls are drawn in one row, in two rows
(Pause/Resume over Stop/Failures) on narrower terminals, or not at all on tiny
ones, where `r` still resumes. The header then shrinks from wide to compact to
a one-line status, and Running and Recent failures panels use only the rows
left, with `No running Cases.` and `No failures yet.` when empty. Adjacent
Cases of the same source show their `| path | corpus` context once. Try
resizing the terminal while the admission-control group runs: the runner state
never changes with the layout.

Use Enter to inspect a selected failure, Up/Down to scroll the current block,
Left/Right to change 256-byte blocks (then stdout/stderr), and `v` to toggle
Readable/Raw. Escape/Backspace return; `q` returns to the live dashboard or
exits final inspection. Final logical ordering preserves the selected Case.
A naturally completed run exits 1 because this group contains a deliberate failure.

Ctrl+C during the run or in the failure view interrupts it cooperatively: the
terminal is restored by the Tool's ordinary cleanup, already started Cases are
allowed to finish, and the exit status is 130. A process killed by a signal
that cannot be handled, such as `SIGKILL`, cannot restore the terminal.

Failure lists show human-readable Case selectors and logical source paths;
details put the path on its own row and include corpus identity when space
permits. PASS requests green, FAIL red and INFRA yellow. The selected failure
has both reverse video and a `>` marker. Color is supplementary, so monochrome
terminals remain usable. A diagnostic gets a separate row only when one exists.
Captured output stays escaped, with cyan stdout and red stderr headings and
default foreground for the captured contents:

```text
FAIL reports a deliberate failure
tests/FailingTest.protos
corpus: project/corpus/test-tool-tui-example
(up/down: rows, left/right: blocks/streams, v: mode)
[stdout readable 0..19]
computed 1 + 1 = 2
```

Opaque CaseRefs remain internal identities, unchanged in existing machine-readable
and captured-output protocols. Names and paths are presentation data from the
authoritative CasePlan.

Use the Native distribution's launcher explicitly: the checkout's `bin/protos`
selects the JVM path unless a Native distribution payload is present in the
appropriate installation layout. JVM execution requires the explicit official
FFM provider shown above.

```text
/path/to/native-distribution/bin/protos test --tui --project . --group passing
```

closes the Screen automatically after the run and exits 0.

See [the Test Tool guide](../../../docs/guide/tools/test-tool.md#interactive-presentation---tui)
for prerequisites and limitations.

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

To leave time for Pause/Resume and Stop with draining, run the optional admission
group. Its eight Cases each await an explicit five-second monotonic deadline;
the first deliberately fails and its capture spans several evidence blocks.
This is demonstration pacing, not a performance assertion:

```sh
protos test --tui --project . --group admission --jobs 4 --allow-timing
```

Pause before all eight are admitted, then resume; request Stop and reject once,
then request and confirm while work remains unadmitted. Inspect the first failure
with `i` while other Cases run. The ordinary default and passing groups keep
their grant-free behavior. Use the same explicit provider path on the JVM.
