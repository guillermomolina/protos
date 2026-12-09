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

The live view shows the counters and the running Cases. When the run ends, the
failing Case stays selected in the failure view: press Enter to inspect it,
up/down to scroll its escaped captured output, Escape or Backspace to go back,
and `q` to dismiss. The exit status is 1 because a Case failed.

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
(up/down: scroll, escape: back, q: quit)
[stdout]
computed 1 + 1 = 2\n
[stderr]
\x1b[31mexpected 3\x1b[0m\n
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
