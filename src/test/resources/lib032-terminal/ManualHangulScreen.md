# Manual Hangul Screen acceptance

Run from the repository root in an interactive UTF-8 terminal. Use candidate
launchers containing these file edits. No acceptance results are recorded here.
The layout requires at least 16 rows and 76 columns. Do not pipe input/output.

For an extracted JVM distribution (its `bin/protos` wrapper enables native access):

```sh
/path/to/extracted-jvm/bin/protos --allow-library ncursesw=libncursesw.so.6 \
  --allow-library libc=libc.so.6 src/test/resources/lib032-terminal/ManualHangulScreen.protos
```

For an installed Native Image distribution:

```sh
/path/to/native-prefix/bin/protos --allow-library ncursesw=libncursesw.so.6 \
  --allow-library libc=libc.so.6 src/test/resources/lib032-terminal/ManualHangulScreen.protos
```

These are the existing Linux system-library aliases; do not add FFI grants or
substitute another renderer. Repeat both launcher runs in xterm and a representative
modern emulator such as Kitty. For example, from the repository root:

```sh
xterm -geometry 100x24 -e /path/to/extracted-jvm/bin/protos \
  --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 \
  src/test/resources/lib032-terminal/ManualHangulScreen.protos
kitty -- /path/to/native-prefix/bin/protos \
  --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 \
  src/test/resources/lib032-terminal/ManualHangulScreen.protos
```

Swap launchers to complete the four-run matrix. Set the emulator to a sufficient
geometry and keep it fixed during each run. Record launcher/runtime version and
candidate revision, OS, ncursesw/libc backend versions, emulator/version, font,
`TERM`, locale (`LANG`, `LC_ALL`, `LC_CTYPE`) and geometry with every observation.

Before pressing a key, check all four forms against the ASCII ruler: they start
at zero-based column 20, occupy exactly two columns, and their following `|`
markers sit at column 22. Check complete clipping at the right edge: only R
appears on that row. Check the complete bottom-right two-column form and its
foreground when colors are supported. Press a key for the overwrite phase:
rows 3 and 5 show L at column 20; rows 4 and 6 show C at column 21. The original
graphemes must disappear completely, with no residual half, and all following
markers remain at 22. The bottom-right form becomes only C at the last column.
Escape exits from the first phase; any key exits from the second. Verify terminal
echo, input mode and normal display are restored, including on an error.

The automated `dist/terminal_screen_pty.py` acceptance requires contiguous exact
UTF-8 bytes for each original Hangul sequence in its own presentation stage.
That proves emitted scalar identity, not physical cell placement. These manual
runs observe placement in a real emulator and do not require pixel-identical
rendering. Neither visual inspection nor PTY bytes alone constitute automated
cursor-position measurement. Record any independently obtained direct cursor
measurements separately with their method; this program performs no cursor
queries. Record each result as observed, failed or not run, never inferred.

A native storage failure or incompatible representative emulator placement is a
feasibility failure: stop before integration and report the exact evidence for
owner review. Do not bypass the backend or normalize the text to obtain success.
