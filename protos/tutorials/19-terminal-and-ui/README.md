# 19. Terminal screens and semantic user interfaces

This chapter moves from authority-free widget objects to programs that draw on
a real terminal. Run every command from the product root of a source checkout.

| Lesson | What it teaches | Needs |
|---|---|---|
| [`01-semantic-widgets.protos`](01-semantic-widgets.protos) | `std:ui` Label, Button, TextBox, CheckBox, Row, Column, Dialog, Panel and ProgressBar as ordinary objects: state, `toggle()`, Button results, weights, frozen child snapshots, validators | nothing; standalone CLI |
| [`02-first-screen.protos`](02-first-screen.protos) | `Screen.openControlling()`, `size()`, `clear()`, `put()`, `present()`, Escape with `nextEvent()`, close in `ensure` | controlling terminal and library grants |
| [`03-unicode-and-presentation.protos`](03-unicode-and-presentation.protos) | `textWidth()` versus String size, combining, wide, fullwidth and bounded modern Hangul text, colors, reverse video and styled spaces | controlling terminal and library grants |
| [`04-keyboard-and-resize.protos`](04-keyboard-and-resize.protos) | Text, key and resize events, `null` on timeout, recomposing for the current geometry | controlling terminal and library grants |
| [`05-modal-dialog.protos`](05-modal-dialog.protos) | `Terminal.showModal()` over draft widgets, a validator, committing only on acceptance, `Terminal.message()` | controlling terminal and library grants |
| [`06-clipboard.protos`](06-clipboard.protos) | `std:clipboard`: explicit socket and seat, `null` versus `""`, limits and errors, `writeText()` served by `poll()`, `close()` that stops serving without clearing | Wayland compositor and the libc grant |
| [`07-regional-presentation.protos`](07-regional-presentation.protos) | Panel, exact ProgressBar, borrowed `presentationOn`, draw/handle, local style and enablement; caller clear/present/close | controlling terminal and library grants |
| [`14-managed-caret.protos`](14-managed-caret.protos) | `cursor: "managed"`, per-publication `present(cursor:)` descriptors, styles, `null`, wide lead cells | controlling terminal and library grants |
| [`15-rich-text-editing.protos`](15-rich-text-editing.protos) | Rich `TextBox(editing: true)` and `Editor.replaceRange`: selection, revisions, exact undo/redo, `setText` reset | nothing; standalone CLI |
| [`16-input-history.protos`](16-input-history.protos) | Caller-supplied committed-entry history: frozen snapshots, atomic `setHistory`, nothing recorded implicitly | nothing; standalone CLI |
| [`17-timed-list-activation.protos`](17-timed-list-activation.protos) | Explicit ListBox double-click with `doubleClickMs` and `handle(event, observedAt:)` sampled from granted Timing | controlling terminal, library grants and `--allow-timing` |

## The authority-free lesson

Lesson 01 imports only `std:ui` and `std:test/assertions`. Creating widgets
and dialogs displays nothing and needs no grant:

```sh
bin/protos protos/tutorials/19-terminal-and-ui/01-semantic-widgets.protos
```

It prints deterministic results, written as comments next to each `print`,
and is executed by the standalone-CLI learning-material regression.

## The terminal lessons

Lessons 02–05 and 07 need an actual controlling terminal: run them in an interactive
terminal window, not with redirected or captured output, and not from a
service without a terminal. They write nothing to standard output while the
Screen is active and are therefore not run by the automated print-based
regression.

The supported backend is Linux x86-64 with the system wide-character curses
library. Neither library is bundled; the host authorizes both explicitly:

```sh
protos --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 \
       PROGRAM
```

The installed Native executable integrates the foreign provider and needs
only these grants, restricted to its registered C signature set. On the
portable JVM, also load the external FFM provider JAR, as for the other
native-library lessons (see the
[FFM provider guide](../../../docs/guide/interop/ffm-provider.md)):

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar \
           --allow-library ncursesw=libncursesw.so.6 \
           --allow-library libc=libc.so.6 \
           protos/tutorials/19-terminal-and-ui/02-first-screen.protos
```

Other platforms and terminal backends are not supported, and the grants do not
make arbitrary native signatures available.

Run each lesson separately from the product root with a compatible integrated
Native executable on `PATH`:

```sh
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/02-first-screen.protos
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/03-unicode-and-presentation.protos
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/04-keyboard-and-resize.protos
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/05-modal-dialog.protos
```

For each portable JVM invocation, replace `protos` with
`bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar`,
using the existing compatible provider JAR described above.

What to observe:

- **02**: a heading and three lines; resizing redraws them; Escape restores
  the terminal and returns to the shell prompt.
- **03**: each sample with its measured columns and its scalar count. ASCII
  `Hello` measures 5, the combining `e\u{301}` 1 column but 2 scalars, wide
  CJK and fullwidth text 2 columns per character, and each supported modern
  Hangul form 2 columns. A backend that does not support a Hangul sequence
  shows "not admitted" instead. A joined emoji sequence is reported as
  rejected; the styled samples show colors, reverse video and a styled run of
  spaces.
- **04**: Up and Down move the highlighted item, Enter records it, typed
  characters appear on the last line, resizing recomposes the list, Escape
  leaves.
- **05**: the dialog edits a draft. Apply with an empty name shows the
  validation message and keeps the dialog open; Apply with a name commits it;
  Discard or Escape keeps the original preferences, and the closing message
  shows both the kept value and the discarded draft. The dialog uses the
  default modern appearance (padded button faces with complete focus styles,
  Unicode borders when the terminal measures them as one cell); the
  closing message passes `appearance: "plain"` and keeps the historical
  `">[ OK ]<"` ASCII strings and neutral colors.

Closing in `ensure` attempts to restore the terminal state owned by the Screen;
observe the close result. Abrupt process termination and backend restoration
failures can prevent restoration; see the [closing contract](../../../docs/guide/library/terminal.md#closing).

## The clipboard lesson

Lesson 06 uses the desktop clipboard of a Wayland compositor that exposes the
`ext_data_control_manager_v1` protocol (for example recent Sway). It needs no
terminal, only the `libc` grant, and you pass the compositor socket and the
seat explicitly; Protos never reads `WAYLAND_DISPLAY` or `XDG_RUNTIME_DIR`
itself:

```sh
protos --allow-library libc=libc.so.6 \
       protos/tutorials/19-terminal-and-ui/06-clipboard.protos \
       "$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" seat0
```

It reports what it read, publishes `copied by lesson 06`, serves it while it
polls, and closes. Paste in another application while it runs. After it
closes, the lesson no longer serves the text; a clipboard manager may already
have kept a copy, so neither disappearance nor persistence is guaranteed.
This is neither the clipboard of a
remote terminal nor a browser clipboard. The lesson reports through an
explicit Process writer, so the automated print-based regression does not
launch it. To combine a Clipboard with a Screen, serve it from the single event
loop with `clipboard.poll()` before each `screen.nextEvent(timeout)`, as the
[terminal clipboard example](../../examples/clipboard/terminal-clipboard.protos)
does.

## Further reading

- [Terminal screens guide](../../../docs/guide/library/terminal.md)
- [Semantic widgets and terminal dialogs guide](../../../docs/guide/library/ui.md)
- [Wayland clipboard guide](../../../docs/guide/library/clipboard/README.md)
- Cookbook: [interactive screen](../../examples/terminal/screen.protos),
  [elementary mouse input](../../examples/terminal/mouse-events.protos),
  [drag reports and desktop keys](../../examples/terminal/desktop-input.protos),
  [confirmation](../../examples/ui/confirmation.protos),
  [server configuration](../../examples/ui/server-configuration.protos),
  [a dialog on a borrowed Screen](../../examples/ui/borrowed-screen.protos) and
  [extended colors](../../examples/terminal/extended-colors.protos)

## Borrowed regional composition

Lesson 07 keeps the existing modal lessons intact and introduces the caller's
single event loop. Run it with the same terminal/library grants:

```sh
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/07-regional-presentation.protos
```

Tab changes focus, Enter/Space advances progress, and Close or Escape exits.
The application acquires Screen, clears and publishes frames, passes events to
`handle`, adjusts `setEnabled` after the callback returns, and closes in `ensure`.
The regional presentation owns none of those duties. No-fit draws nothing;
resize requires a successful new draw before interaction. Regional writes follow
Screen's normal wide-glyph overwrite rules, including a glyph crossing a border.
Before drawing, the lesson asks `presentation.measure()` for the panel's minimum
extent; when the terminal is smaller it draws a one-line plain presentation of
the same ProgressBar instead. `measure()` writes no cells and never makes a
presentation interactive: only a successful `draw` does.

## Exact editor model and borrowed presentation

[08-editor-model.protos](08-editor-model.protos) needs no grants. It separates
exact document text from display, selects scalar grapheme boundaries and exercises
one-unit undo/redo with monotonic revisions. CRLF and combining sequences stay whole.

[09-editor-presentation.protos](09-editor-presentation.protos) uses the same
ncursesw/libc grants as lesson 07. Screen opens with `keys: "editing"` for native
editing keys. The caller owns focus, event dispatch, clear/present and `ensure`
close. Editor and editorOn acquire no Screen and own no loop. Tab and unsupported
text are projected without changing the model; Escape exits the example. There
is no persistence, clipboard or application menu in these lessons. The lesson
opens its Screen with `colorPairs: Terminal.colorPairs()` and passes
`extendedColors: true` to `editorOn`, so the editor uses its extended surface,
status band and highlighting colors.

## Managed caret, rich editing and explicit activation

[14-managed-caret.protos](14-managed-caret.protos) opts into
`cursor: "managed"` and publishes its own descriptors: each `present(cursor:)`
marks one lead cell for that publication only, a `null` cursor hides it, and
the pending image never stores it. Lesson 09 with `--managed` shows the same
publication driven by `editorOn(caret: "bar", editing: true)`, where Insert
toggles INS/OVR (bar versus block).

[15-rich-text-editing.protos](15-rich-text-editing.protos) and
[16-input-history.protos](16-input-history.protos) need no grants and are run
by the standalone-CLI regression. They separate the model (exact text,
selection, revision, undo/redo) from the committed-entry history the
application supplies, and lesson 13 now uses a rich chooser Name.

[17-timed-list-activation.protos](17-timed-list-activation.protos) adds
`--allow-timing`: the program samples `timing.monotonicNanoseconds()` and
passes it to `desktop.handle(event, observedAt:)`; the desktop never reads a
clock or acquires Timing.

Physical cursor shapes are accepted manually on Konsole (see the
[terminal guide](../../../docs/guide/library/terminal.md#manual-acceptance-on-konsole));
the automated PTY scenarios only prove the requests and renditions sent.

```sh
protos --allow-timing --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/17-timed-list-activation.protos
```

## Extended colors

[10-extended-colors.protos](10-extended-colors.protos) uses the same grants.
Besides the nine color names, `put` accepts palette indexes `"color0"` to
`"color255"` (`"color0"`..`"color7"` are the basic colors) and exact RGB
`"#rrggbb"` in lowercase. A palette index shows whatever the terminal is
configured to show for it; RGB names exact components.

Color pairs are prepared once, when the Screen is acquired: pass the
combinations you will draw as `colorPairs`, at most 256 two-color Arrays.
`Terminal.colorPairs()` answers the pairs the extended widget styles use, and
ordinary Arrays compose it with your own. A pair you did not declare still
draws: its prepared foreground over the default background, or else the
nearest basic foreground. The style you wrote is never changed.

```sh
protos --allow-library ncursesw=libncursesw.so.6 --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/10-extended-colors.protos
```

Every existing call keeps working, and lessons 02 to 07 deliberately stay on
the basic colors. On recognized 8- or 16-color profiles RGB approximates to
the nearest nominal palette color; on recognized conventional 256-color
profiles it uses the nearest extended index. Direct RGB is exact only where
representable by a verified direct profile and an admitted pair. Values
colliding with reserved indexes approximate to the nearest representable RGB;
unknown profiles and unavailable pairs use the bounded basic degradation.
Monochrome terminals keep reverse video and text. No `TERM` changes or escape
sequences are needed in your program.

## Drag reports and desktop keys

The [desktop input example](../../examples/terminal/desktop-input.protos)
explicitly opens `Screen.openControlling(mouse: "drag", keys: "desktop")`:

```sh
protos --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 \
       protos/examples/terminal/desktop-input.protos
```

On the portable JVM:

```sh
bin/protos --foreign-provider-path target/ffm-provider/protos-ffm-provider.jar \
           --allow-library ncursesw=libncursesw.so.6 \
           --allow-library libc=libc.so.6 \
           protos/examples/terminal/desktop-input.protos
```

It shows `f1` … `f12`, `backTab`, and every press, `drag` and release with its
zero-based coordinates and modifiers. A terminal that cannot provide drag
reporting refuses acquisition with `ScreenError` kind `"unsupported"`; the
library never downgrades. You may request `mouse: "buttons"` or `"none"`
instead, but only explicitly.

### Manual acceptance

These steps have not been recorded as passing for any emulator; run them on
KDE Plasma Wayland with Konsole and on at least one other emulator whose
actual terminfo entry is admitted by the SGR backend (for example xterm).
Do not override TERM or install a replacement terminfo entry.
For each run, record:

1. The terminal emulator and its version, the desktop session, `echo $TERM`,
   and the Protos runtime version (`protos --version`).
2. The actual `Km` and `XM` capabilities: `infocmp -1x | grep -E 'kmous|XM'`.
3. The terminal attributes before the run: `mkdir -p target/i212-manual` followed by `stty -g > target/i212-manual/before.txt`.
4. Each of F1–F12 and Shift+Tab: whether the example shows `f1` … `f12` and
   `backTab`, or whether the emulator or desktop kept the key.
5. Press, drag and release with the left, middle and right buttons: whether
   each `drag` shows the correct button, cell and modifiers. Note any button
   the emulator does not deliver (for example plain dragging kept for text
   selection).
6. Resize the window, then drag again; resize back and check that the
   redrawn Screen still reports drags.
7. Exit with Escape, then record `stty -g > target/i212-manual/after.txt` and compare `target/i212-manual/before.txt` with `target/i212-manual/after.txt`, and move
   the pointer to check that no mouse reports appear as typed text.
8. Repeat with `protos --cooperative-interrupt` (plus the same grants) and
   Ctrl+C instead of Escape; expect exit status 130 and the same restoration.

## Cooperative interruption exercise

Run the [cooperative Screen example](../../examples/terminal/cooperative-interruption.protos)
with explicit independent grants on Linux x86-64:

```sh
protos --cooperative-interrupt --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 \
       protos/examples/terminal/cooperative-interruption.protos
echo $?
```

For portable JVM, use `bin/protos --foreign-provider-path
target/ffm-provider/protos-ffm-provider.jar` in place of `protos`.
First press Escape: expect normal completion (0). Run again and press Ctrl+C:
expect cooperative cancellation (130), with Screen close observed in `ensure`.
A cleanup/application failure prevails (1); handler-restoration failure is 70.
The option alone grants no library or I/O authority.

The bounded `screen.nextEvent(100)` runs through `readEvent.future().value()`
in the same Actor. An already-resolved Future is not a reliable suspension, and
CPU-bound code has no implicit checkpoint. Repeated Ctrl+C does not pierce
cleanup. External interruption differs from normal Quit confirmation and can
abandon unsaved in-memory data; it does not roll back committed operations,
autosave or guarantee restoration under forced termination.


## Borrowed desktop and independent scrolling

[10-terminal-desktop.protos](10-terminal-desktop.protos) is the standalone
lesson corresponding to the [desktop example](../../examples/terminal/desktop.protos):
independent models, menus, horizontal/vertical tabs, overlapping windows,
tiling/cascade and explicit close requests.
[11-scrollable-content.protos](11-scrollable-content.protos) implements the
[generic log viewer](../../examples/ui/log-viewer.protos) without an Editor.
Its adaptive page follows the desktop content height. Resize preserves the
range and clamps its offset; Tab and arrow/page/Home/End operate the focused
range, wheel and drag operate on the scrollbar, and File/First and File/Last
move to the ends. Both lessons execute directly without importing SOURCE
files outside their authorized direct-file root. Both desktop examples acquire their Screen with
`colorPairs: Terminal.colorPairs()` and use `extendedColors: true` on the
borrowed desktop. This applies the extended policy to the menu, workspace,
tabs, frames, editor, scrollbar, status and overlay without changing input
or layout. Omit the Boolean to retain the basic modern desktop. Plain stays
neutral with textual state markers; modern may lose distinctions when colors
and reverse collapse physically.
The [10-extended-colors.protos](10-extended-colors.protos) lesson remains the
separate exercise for Screen color declarations and degradation.
Use the same ncursesw/libc grants as lessons 02–09 (and the JVM FFM
provider when applicable). Pass `--keyboard-only` after the lesson path to choose
mouse:none/keys:basic explicitly; otherwise drag/desktop is requested and
unsupported admission fails without downgrade.

Escape opens menus, arrows and Enter choose commands. Window/Next and Previous
reach every member independently of strip overflow. View/Scroll Vertically or
Horizontally requests `focus(view,part:)` outside the guard; arrows/page/Home/End
then change viewport only. With vertical tabs, drag the sidebar divider with
the left button, or choose View/Resize sidebar: Left/Right resize, Home/End
reach the limits, Enter confirms and Escape cancels. The confirmed width is
kept for every document of the desktop. Escape or Tab returns to editing; the next editing
Tab inserts HT. A compact editor hides tracks but shows V/H focus in status.
Horizontal extent covers visible logical lines only, and explicit scrolling
changes neither selection nor history. Modal shrink retains exclusive input:
hidden Enter/F2/F6/click cannot affect background, and Escape cancels only with
actually drawn `Esc Cancel`. Enlarge to restore the same overlay.

The application owns the Screen and its loop/close, and processes recorded menu
requests after handle. No widget publishes or closes implicitly. These lessons
are manual terminal exercises, not print-based regression fixtures. No emulator
compatibility or benchmark result is inferred; record actual terminal/profile
and JVM/Native acceptance separately as described above.

## Finite choices, Unicode fields and FileChooser

[12-selection-form.protos](12-selection-form.protos) is a standalone lesson
corresponding to the reusable [selection form](../../examples/ui/selection-form.protos). Use the same
ncursesw/libc grants as lesson 05. Choose ListBox rows with arrows/page keys;
Enter activates separately. Open ComboBox with Enter, preview with arrows,
cancel with Escape or Tab, or commit with Enter. RadioGroup wraps and skips
disabled options. Edit the raw Unicode Name with Home/End, Left/Right,
Backspace/Delete; combining graphemes stay whole and escaped controls remain
exact data. Notice the separate value surfaces of TextBox and ComboBox:
labels remain on the containing surface and modern TextBox has no brackets.
The example uses extended modern colors; pass `--plain` after the
path to choose plain explicitly. The owned modal uses editing keys, not mouse.

[13-file-chooser.protos](13-file-chooser.protos) is a standalone lesson
corresponding to the [FileChooser example](../../examples/ui/file-chooser.protos)
in a borrowed desktop. Grant a directory explicitly, for example:

```sh
protos --allow-filesystem=protos/examples --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 protos/tutorials/19-terminal-and-ui/13-file-chooser.protos
```

The example also accepts `--plain` and `--keyboard-only` after its path.
The keyboard-only profile uses none/editing; the default uses drag/desktop,
without automatic downgrade. Tab reaches Files, Name, accept and Cancel;
Up is skipped at root. In modern appearance the three-cell Up face and the
inset footer buttons belong to one continuous dialog surface. Choose a
directory then accept its trailing slash,
or activate it with Enter in Files. Navigate back with Up. Typed relative
paths and explicit trailing slash are intents, not filesystem authority.
The example records a request inside the callback, enumerates outside the
presentation guard, checks the exact snapshot and reports the final accept
intent after closing Screen. It performs no file open/write/delete. A failed
listing or oversized observation is explicit; no silent truncation occurs.
Shrink and recover the same overlay, and cancel with Escape or a visible
Cancel/close control. No implicit dismissal happens inside callbacks.

These are manual exercises. Portable JVM also needs the FFM provider;
physical visual acceptance and executable regressions are separate checks.
