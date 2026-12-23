# Terminal screens: `std:terminal/screen`

Use `std:terminal/screen` to draw text at row/column positions of the
terminal your program runs in, read keys, and react to window resizes.

The normative authority is [TERMINAL.md](../../../spec/io/TERMINAL.md).
This guide explains the Standard Library contract; it adds no Core terminal
type and no Prelude binding.

```protos
Screen: import("std:terminal/screen")
screen: Screen.openControlling()
(() => {
    screen.put(0, 0, "Hello", "green")
    screen.put(1, 0, "Press Escape to exit")
    screen.present()
    done: false
    while(!done) {
        event: screen.nextEvent(500)
        if(event !== null) {
            if((event.kind == "key") && (event.key == "escape")) { done = true }
        }
    }
}).ensure(() => screen.close().value())
```

The complete interactive demonstration is
[`protos/examples/terminal/screen.protos`](../../../protos/examples/terminal/screen.protos).

For dialogs and forms (confirmations, messages, text fields, check boxes and
validation) built from semantic widgets instead of individual cells, use the
higher-level [`std:ui` and `std:ui/terminal`](ui.md) library, which presents
on this Screen, including borrowed non-modal regions via `presentationOn`.
The application retains clear/present/poll/close for regional composition;
normal wide-grapheme overwrite can clear a footprint across a region boundary.

## Learning progression

The [terminal and UI tutorials](../../../protos/tutorials/19-terminal-and-ui/README.md)
build up the Screen step by step; each needs a real controlling terminal and
the library grants shown below:

1. [A first Screen](../../../protos/tutorials/19-terminal-and-ui/02-first-screen.protos)
   — acquisition, `size()`, `clear()`, `put()`, `present()`, Escape, close.
2. [Unicode and presentation](../../../protos/tutorials/19-terminal-and-ui/03-unicode-and-presentation.protos)
   — `textWidth()` versus String size, wide, combining and bounded modern
   Hangul text, colors, reverse video and styled spaces.
3. [Keyboard and resize](../../../protos/tutorials/19-terminal-and-ui/04-keyboard-and-resize.protos)
   — text, key and resize events, timeouts and recomposition.

The cookbook adds the complete
[interactive demonstration](../../../protos/examples/terminal/screen.protos)
an [elementary mouse example](../../../protos/examples/terminal/mouse-events.protos)
and a [drag and desktop-key example](../../../protos/examples/terminal/desktop-input.protos).
Dialogs on a Screen are covered by the [UI guide](ui.md).

Keep these points in mind throughout:

- Default acquisition does not enable mouse reporting; explicit
  `mouse: "buttons"` or `mouse: "drag"` can fail with `ScreenError` kind
  `"unsupported"`, and is never downgraded.
- `textWidth()` measures logical columns of the whole text before clipping;
  it is not `String.size()`.
- Unicode admission is bounded: modern Hangul is admitted only in the forms
  listed below, and other complex sequences are rejected.
- Observing a resize does not present pending content.
- Drawing, measurement and input are synchronous in the RootActor.
  Closing answers a Future whose completion must be observed.
- `close()` restores the terminal state the Screen changed, within the
  limitations described under [Closing](#closing).

## Acquiring the terminal

Importing the module does nothing: it loads no native library and changes no
terminal state. `Screen.openControlling()` explicitly acquires the controlling
terminal of the operating-system process (the device behind `/dev/tty`). Your
program's standard input and output are not used and do not need to be a
terminal; there is no fallback that writes escape sequences to standard
output. Without a controlling terminal, acquisition signals `ScreenError`
with kind `"noTerminal"`.

The initial backend is Linux x86-64 with the system wide-character curses
library. Neither library is bundled; the host authorizes both explicitly:

```sh
protos --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 program.protos
```

Without these grants, `openControlling()` fails with the ordinary foreign
authorization errors; they are not converted into `ScreenError`.

## One Screen, owned by the RootActor

Only the Process's RootActor can acquire a Screen; from any other Actor
`openControlling()` signals an ordinary `Error`. At most one Screen is active
per Process: a second `openControlling()` signals `ScreenError` with kind
`"busy"` until restoration and retirement of the controlling-terminal
resources are confirmed. A Screen cannot
be sent to another Actor (`NonTransferableValue`), but the geometry and event
objects it answers are ordinary frozen data that can.

## Coordinates and geometry

Rows and columns are zero-based. `screen.size()` answers a fresh frozen
object `{ rows, columns }` describing the Screen's current logical geometry;
both are always positive. The initial geometry comes from the terminal's
physical size; later it changes when `nextEvent()` answers a resize event.
Calling `size()` does not query the terminal. The `LINES` and `COLUMNS`
environment variables are ignored.

## Drawing is pending until `present()`

`put(row, column, text, foreground: "default", background: "default", reverse: false)`
and `clear()` change only a pending logical image; nothing appears until
`present()`. Reading events never
presents either. `row` and `column` must be exact Integers inside the current
geometry; every argument is validated before anything changes, and invalid
arguments signal an ordinary `Error`.

Text never wraps or scrolls. It is clipped at the right edge, and a
two-column character that does not fit is left out entirely. Writing over
either half of a wide character clears all of it.

`foreground` and `background` independently accept `"default"`, `"black"`,
`"red"`, `"green"`, `"yellow"`, `"blue"`, `"magenta"`, `"cyan"` or `"white"`.
Each defaults to its respective terminal default. `reverse` accepts exactly
Boolean `true` or `false` and defaults to `false`; it requests inversion of the
whole appearance, including default colors. Existing positional foreground
calls continue to work.

```protos
screen.put(0, 0, "Selected",
    foreground: "white",
    background: "blue")

screen.put(1, 0, "Focused", reverse: true)

screen.put(2, 0, "          ", background: "blue")
screen.present()
```

Each write supplies a complete style for its graphemes, including explicit
spaces. There is no style inheritance: a subsequent `screen.put(0, 0, "Plain")`
uses both defaults and no reverse. Empty text creates no styled cells. Clear
and resize remove all contents and styles. Presentation leaves the pending
image available for later presentation.

A monochrome terminal may show both colors as defaults; reverse is requested
independently, though its rendering depends on the backend. On color terminals,
failure to start colors, enable defaults or initialize the existing eight
foregrounds still signals `"unsupported"` during acquisition. If an additional
color combination is unavailable, the Screen keeps its requested logical style
but renders the requested foreground over the default background, preserving
the reverse request. This limitation stays stable for that Screen and does not
depend on drawing order. Foreign invocation errors retain their existing
categories.

### Indexed and RGB colors

Besides the nine names, both colors accept `"color0"` to `"color255"` (palette
indexes; `"color0"`..`"color7"` mean the same as `"black"`..`"white"`) and
`"#rrggbb"` RGB written with exactly six lowercase hexadecimal digits:

```protos
screen.put(0, 0, " Build ", foreground: "color252", background: "color235")
screen.put(1, 0, " Ready ", foreground: "#86efac", background: "#1e293b")
```

`"#FFFFFF"`, `"#fff"`, `"color07"` and `"color256"` are ordinary argument
errors. An index names whatever the user's terminal palette shows for it; an
RGB color names exact components. When an index has to be approximated, the
Screen uses the conventional xterm values as a nominal palette.

Every existing call keeps working: a Screen opened with `openControlling()`
admits the new colors too, but has prepared only the basic combinations, so an
extended color is shown as the nearest basic foreground over the default
background.

### Declaring color pairs before acquisition

Terminal color pairs are prepared once, during acquisition, never while
drawing. Declare the combinations you will draw:

```protos
screen: Screen.openControlling(colorPairs: Array(
    Array("color252", "color235"),
    Array("#86efac", "default"),
    Array("default", "#334155")))
```

`colorPairs` admits `null` (the default) or an Array of at most 256
two-color Arrays, validated (after `mouse` and `keys`) before anything is
acquired; the Screen keeps its own copy, removing duplicates. Each additional
foreground is prepared over the default background, then each declared pair.
When drawing, a declared pair uses its prepared rendition; an undeclared
combination falls back to its prepared foreground over the default
background, then to the nearest basic foreground. Your logical style is never
changed, and nothing grows while drawing.

Representation depends on the established terminal profile and the pairs
actually admitted during acquisition. RGB is approximated to the nearest
nominal palette color on recognized 8- and 16-color profiles and to the
nearest of the 240 extended indexes on recognized conventional 256-color
profiles. Verified direct 24-bit profiles preserve packed RGB except when a
value collides with a reserved palette index; then the nearest representable
RGB is selected. Nominal distance does not guarantee perceptual equivalence,
and the terminal's configured palette and defaults may differ. Unknown or
ambiguous profiles use the basic representation. Monochrome retains the
independent reverse request. A rejected optional pair is a representation
limit, not an Error; foreign and operational Errors still propagate. No
application needs to override `TERM` or emit ANSI color sequences.

If presentation fails, `present()` signals `ScreenError` with kind
`"render"`; afterwards drawing and text measurement are unavailable, but `close()` still restores
the terminal.

### Forcing a complete redraw

`present(forceRedraw: false)` takes one optional Boolean. Omitted or `false`,
presentation behaves exactly as described above. `true` republishes the
complete pending image physically, even when nothing in it changed:

```protos
// Something outside this Screen wrote over the terminal.
screen.present(forceRedraw: true)
```

A forced redraw changes neither the pending cells and their styles nor the
geometry, queued input or Screen ownership, and it answers the same Screen.
`forceRedraw` accepts exactly `true` or `false`; any other value signals an
ordinary `Error` before anything is written. A closed or failed Screen reports
its existing lifecycle or `"render"` failure first. A forced redraw that fails
is an ordinary presentation failure with kind `"render"`.

A forced redraw repairs earlier disturbance only. Output written by another
writer while or after the frame is published is not prevented, so the display
is restored by the next complete presentation that follows the disturbance.

## Unicode text

Text is split into user-perceived characters (Unicode 17 grapheme clusters).
Each one must fit a terminal cell: ASCII and most scripts take one column,
wide East Asian characters take two, and a base character may carry
combining marks (`"e\u{301}"` is one cell). Controls, tabs, newlines, lone
combining marks, emoji sequences joined with ZWJ or modifiers, flags and
similar clusters are rejected with an ordinary `Error`, and the whole call
then changes nothing. Text is never normalized or replaced.

The bounded modern Hangul forms L+V (`"\u{1100}\u{1161}"`), L+V+T
(`"\u{1112}\u{1161}\u{11AB}"`) and LV+T (`"\u{D558}\u{11AB}"`) may
occupy two columns when the backend supports their exact scalar sequences.
L is U+1100–U+1112, V is U+1161–U+1175, T is U+11A8–U+11C2, and LV is a
precomposed syllable in U+AC00–U+D7A3 with offset from U+AC00 divisible by 28.
The first scalar must have native width two and the others width zero, with
all scalars preserved in one cell occupant. Additional marks are not admitted
through this extension. The original String remains unchanged; unsupported
sequences still reject the complete `put` operation. This does not promise
general Korean-script coverage or identical rendering in every emulator.

## Measuring text

`screen.textWidth(text, allowUnsupported: false)` answers an exact Integer counting logical terminal
columns. `String.size()` counts Unicode scalars instead: `"Hello"` measures
5 columns, `"A\u{4E2D}B"` measures 4, and `"e\u{301}"` measures 1 despite
containing two scalars. Empty text measures zero.

Measurement admits the complete String under the same Unicode and backend
rules as `put()`, including text beyond the Screen's right edge. Invalid text
signals an ordinary `Error` without a partial answer. Ambiguous character
widths depend on the backend, consistently for the same Screen. Measurement
is independent of geometry and pending content; it neither presents output
nor processes input or resize.

Pass `allowUnsupported: true` to receive canonical null for a real
representability refusal, while admitted text keeps the same width and empty
text still gives zero. Non-Strings and non-Boolean options are Errors.
Operational, lifecycle, foreign-provider and locale failures still propagate;
locale restoration must finish before null returns. Neither mode changes the
pending image, and `put` remains strict. This supports visual projection by
[`editorOn`](ui.md#borrowed-editor-presentation) without interpreting Error messages.

For example, center admitted text when it fits:

```protos
text: "Configuration"
width: screen.textWidth(text)
columns: screen.size().columns

if(width <= columns) {
    column: (columns - width).div(2)
    screen.put(0, column, text)
}
```

An active, drawable Screen is required, with the same availability as `put()`.
After close, even invalid arguments signal `IOLifecycleError`; after a failed
presentation, measurement signals `ScreenError` kind `"render"` before
argument validation. Measurement failure itself does not disable drawing.
Locale installation and restoration failures retain the existing `"render"`
and `"restore"` kinds with operation `"textWidth"`; primary and foreign Errors
remain unchanged. The result can be sent to another Actor as ordinary data.
This operation adds no public fitting or grapheme-navigation guarantee, and
widths need not add across arbitrary scalar boundaries. Physical rendering
can differ between terminal emulators.

## Reading events

`nextEvent(timeoutMs)` waits synchronously for at most `timeoutMs`
milliseconds (an Integer from 0 to 2147483647; 0 only polls and never
waits, not even to tell a lone Escape from an escape sequence) and answers
`null` when nothing recognized arrives. A lost or failed terminal signals
`ScreenError` with kind `"input"`. Otherwise it answers one frozen event:

- `{ kind: "text", text }`: one Unicode scalar typed by the user;
- `{ kind: "key", key }`: `up`, `down`, `left`, `right`, `enter`, `escape`,
  `backspace` or `tab`;
- `{ kind: "resize", rows, columns }`: the terminal changed size.

Other keys are skipped. The call blocks the current Actor for its duration; it
does not suspend.

## Elementary mouse input

Request mouse input explicitly for one Screen's lifetime:

```protos
Screen: import("std:terminal/screen")
screen: Screen.openControlling(mouse: "buttons")
(() => {
    screen.put(0, 0, "Press a mouse button; Escape exits")
    screen.present()
    running: true
    while(running) {
        event: screen.nextEvent(500)
        if(event !== null) {
            if((event.kind == "key") && (event.key == "escape")) { running = false }
            if((event.kind == "mouse") && (event.action == "press")) {
                // Mark the pressed cell on the Screen itself.
                screen.put(event.row, event.column, "+", reverse: true)
                screen.present()
            }
        }
    }
}).ensure(() => screen.close().value())
```

Do not print event fields to standard output while the Screen is active; draw
them on the Screen instead. The complete
[mouse example](../../../protos/examples/terminal/mouse-events.protos) shows
every action, button and modifier and handles resize.

The default `mouse: "none"` leaves existing behavior unchanged. The other
admitted values are `"buttons"` and `"drag"` (see
[Dragging](#dragging-with-button-motion-reports)); invalid arguments signal an
ordinary Error.
Mouse capture requires compatible terminal and terminfo configuration. The
initial backend admits SGR cell-coordinate reporting conservatively; requesting
unsupported capture signals `ScreenError` kind `"unsupported"` instead of
silently disabling it. Compatibility with every emulator, multiplexer or custom
terminal description is not promised.

A mouse event has exactly eight slots: `kind`, `action`, `row`, `column`,
`button`, `shift`, `alt`, `ctrl`. Actions are `press`, `release`, `scrollUp` and
`scrollDown`. Buttons are `left`, `middle`, `right`, or `null` for scrolling or
an unidentified release. Coordinates are zero-based Screen cells, checked
against logical geometry at delivery; out-of-bounds reports are discarded.
Modifiers describe the individual report. Events are fresh frozen ordinary data
that can be sent to another Actor.

Partial reports survive a timeout without extending `nextEvent`'s budget or
introducing another event loop. Their consumed bytes do not become text events.
Input does not present pending content. Motion, dragging, click synthesis and
horizontal wheel are outside this feature; widgets may interpret elementary
events themselves. Closing restores reporting along with terminal modes.

## Dragging with button-motion reports

`mouse: "drag"` is an explicit opt-in that answers every elementary mouse event
described above plus one more action: `"drag"`, reported while an identified
button is held and the pointer moves to another cell.

```protos
screen: Screen.openControlling(mouse: "drag")
```

A drag event uses exactly the same eight-slot frozen record:

```protos
{ kind: "mouse", action: "drag", row: 7, column: 20, button: "left",
  shift: false, alt: false, ctrl: false }
```

`button` is always `"left"`, `"middle"` or `"right"`; coordinates are zero-based
Screen cells; `shift`, `alt` and `ctrl` are those encoded in that report. A drag
event may arrive without an earlier press, and the Screen never infers held
buttons, modifiers, gestures, click counts or releases from previous reports.
Pointer movement with no button held (hover) is never reported, nor is motion
combined with the wheel. Compose your own gesture state from press, drag and
release if you need it.

Drag is admitted on exactly the terminals admitted for `"buttons"`, and the
backend must also establish button-motion reporting. When it cannot,
acquisition signals `ScreenError` kind `"unsupported"`; the library never
substitutes `"buttons"` or `"none"`. Request one of those yourself if your
application can work without drag. The requested reporting mode is kept across
presentation; if a presentation leaves it uncertain, `present()` fails with
kind `"render"` and later `nextEvent()` calls fail with kind `"input"` until
you close the Screen. Closing deactivates button-motion reporting before the
rest of the terminal restoration, with the same ownership and `"busy"` rules
described under [Closing](#closing).

Actual support depends on the terminal emulator, any multiplexer between it and
the program, and the terminal description: the initial backend requires the
SGR mouse protocol as described above. Some emulators reserve dragging for
their own text selection unless a modifier is held, and may never deliver
those reports; that is a terminal limitation, not an event the Screen invents.

## Resizing

A resize event updates `size()` and discards the pending image. Recompose
everything for the new geometry and call `present()` again.

`nextEvent()` observes physical terminal geometry, including during bounded
input waits and zero-timeout polls. Detection works independently of
`SIGWINCH` delivery, including when an embedding host owns its signal
handling; existing host handlers are left in place. Native notifications can
trigger observation, but unchanged geometry produces no duplicate event and
preserves the pending image. Consecutive changes may coalesce to the latest
observation. Observation uses the same input timeout budget and requires no
additional native library grants. Reconciliation never presents pending
content; drawing remains separate from explicit `present()`.

## Closing

`close()` restores the terminal and releases every resource once. Like other
closable resources, it answers a fresh Future on every call; wait for it with
`close().value()`. A failed close fails with `ScreenError` kind `"restore"`
(or the original foreign error), and every later `close()` observes that same
Error. After close, whether it succeeded or not, operations signal
`IOLifecycleError`. Closing never closes your standard input or output.

If the terminal itself was restored and released but some auxiliary
resource failed to release, the close fails yet a new Screen can still be
opened. If restoring or releasing the terminal itself failed, later
`openControlling()` calls may answer `"busy"`: nothing is retried.

Always close in `ensure`: garbage collection and abrupt process termination
do not restore the terminal.

## How widget presentation uses the Screen

`std:ui/terminal` (see [the widgets guide](ui.md)) consumes only the Screen
operations described here. Its default modern appearance uses
`textWidth(glyph, allowUnsupported: true)` to decide, glyph by glyph, whether
generated box and progress decorations such as `┌` or `█` occupy exactly one
cell; `null` or any other width selects their ASCII fallback for that family.
Generated choice arrows, radio marks and desktop chrome also use complete
family admission. Fixed application titles and labels are still admitted
whole with strict `textWidth(text)`. Raw TextBox values and option captions
are different: the shared projection probes complete graphemes and displays
refused or unsafe ones as reversible ASCII escapes without changing the value. Modern styling uses the ordinary styled
`put(row, column, text, foreground:, background:, reverse:)`. Plain modal
presentations, and plain regional rendering without explicit styles, use the
three-argument `put`; raw-data grapheme probes can still use the opt-in width
query. An explicit regional
`setStyle` still uses the styled `put`, even under the plain appearance.
Screen acquisition, publication, polling and close are unchanged.

With `extendedColors: true`, modern presentations draw extended initial styles.
`Terminal.colorPairs()` answers the pairs those styles use, so an application
that owns its Screen opens it with them, optionally adding its own:

```protos
Terminal: import("std:ui/terminal")
screen: Screen.openControlling(colorPairs: Array(...Terminal.colorPairs(),
    Array("#fde68a", "default")))
```

`showModal`, `confirm` and `message` do this themselves when called with
`extendedColors: true`. Their owned Screen uses `keys: "editing"` in either
color mode. The automatic plan includes selection, mnemonic, pressed, shadow
and composed chooser pairs, including normal/focused field faces, button
surfaces and continuous overlay border/content backgrounds; it remains
bounded to 256 declarations.

## Native editing keys

`Screen.openControlling(mouse: "none", keys: "basic")` keeps existing defaults.
Select `keys: "editing"` to additionally recognize native Home, End, Delete,
PageUp and PageDown as `home`, `end`, `delete`, `pageUp` and `pageDown` key events.
Select `keys: "desktop"` to recognize every editing key plus native F1 through
F12 as `f1` ... `f12` and native BackTab (usually Shift+Tab) as `backTab`.
Only these three String modes are admitted, before native resource acquisition;
`keys` is independent of `mouse`, so `Screen.openControlling(mouse: "drag",
keys: "desktop")` is valid. Function keys beyond F12, modified function keys
and keys the terminal description does not define are skipped. Many emulators
and desktops reserve some function keys (for example F1, F10 or F11) for
themselves; those never reach the program. Unavailable terminal keys are never
synthesized. Mouse, timeout, resize, close
and restoration contracts are unchanged; there is no raw mode or modifier
inference. The [editor example](../../../protos/examples/terminal/editor.protos)
keeps its own loop and borrows Screen to `editorOn`.


### Optional native editing keys

`editingKeys: true` (default `false`) additionally recognizes the native
Insert, Shift+Left, Shift+Right, Shift+Home, Shift+End, Shift+Up, Shift+Down,
Shift+PageUp, Shift+PageDown, Undo and Redo keys as `insert`, `shiftLeft`,
`shiftRight`, `shiftHome`, `shiftEnd`, `shiftUp`, `shiftDown`, `shiftPageUp`,
`shiftPageDown`, `undo` and `redo` under any `keys` profile. They are reported only when the terminal
description defines them and the terminal actually sends them: many emulators
send no distinct Undo or Redo key, and some reserve Shift+arrows or use
Shift+PageUp and Shift+PageDown for their own scrollback. Nothing is
synthesized: there are no modifier slots, no escape-sequence parsing and no
Ctrl-key remapping, so Ctrl+C and other controls keep their mapping.

### Optional Ctrl+letter keys

`controlKeys: true` (default `false`) additionally reports Ctrl+letter as
`ctrlA` ... `ctrlZ` under any `keys` profile, for example for
[menu accelerators](ui.md). Five letters are never reported: Ctrl+C keeps
interrupting the program, and Ctrl+H, Ctrl+I, Ctrl+J and Ctrl+M are Backspace,
Tab and Enter to a terminal. Ctrl+Shift+letter arrives as Ctrl+letter.

```protos
screen: Screen.openControlling(keys: "desktop", editingKeys: true, controlKeys: true)
```

While that Screen is open, Ctrl+Z no longer suspends the program and Ctrl+S and
Ctrl+Q no longer pause and resume output; closing the Screen restores the
original terminal mode. A terminal multiplexer may still keep its own prefix
key, such as Ctrl+B or Ctrl+A.

## Managed cursor

`Screen.openControlling(cursor: "managed")` (default `"legacy"`) hides the
physical cursor and lets each presentation publish one caret:

```protos
screen: Screen.openControlling(keys: "editing", cursor: "managed", editingKeys: true)
screen.put(0, 0, "ab界cd")
screen.present(cursor: { row: 0; column: 2; style: "bar" })
screen.present()   // a null cursor: the caret is hidden again
```

The descriptor is an ordinary Object with exactly `row`, `column` and `style`
(`"barUnderline"`, `"bar"`, `"blinkingBar"` or `"block"`). It belongs to that
one publication: nothing is stored in the pending image, and the next
`present` withdraws it. It must name a cell of the logical geometry that is not
the right half of a wide grapheme; an invalid descriptor, or any descriptor on
a legacy Screen, signals an ordinary Error before any output and leaves the
Screen usable. `forceRedraw: true` reasserts the requested state.

What a terminal can show varies, and the library degrades instead of guessing:

- Acquisition requires cursor visibility control and reverse video; without
  them it fails with `ScreenError` kind `"unsupported"` and is never retried
  as legacy.
- Native shapes are used only when the terminal description declares the
  conventional `Ss`/`Se` sequences exactly; only fixed sequences for a steady
  bar, a blinking bar and a steady block are ever written.
- `"barUnderline"` adds native underline to the cell under the bar only when
  the terminal supports it with that cell's colors; otherwise it is a bar.
- Without native shapes the physical cursor stays hidden and the cell shows its
  own rendition with reverse toggled (pair zero when reverse conflicts with the
  colors). Positive magic-cookie terminals without shapes are refused.
- Many emulators ignore blinking or draw shapes their own way; a sequence
  being sent is not a promise of its physical appearance.

Closing restores normal cursor visibility before curses ends and, only if a
shape was ever requested, writes the conventional reset. That reset restores
the terminal's declared default, not a shape another program had configured.

### Manual acceptance on Konsole

The automated PTY scenarios (`run_managed_cursor` in
`dist/terminal_screen_pty.py`) run under controlled terminfo profiles compiled
privately from `dist/tests/fixtures/terminal/extended-colors.ti` (native shapes,
no shapes, no underline, `ncv` restrictions, basic colors and missing
visibility control). They replay the terminal stream to read the effective
rendition of witness cells, check that visibility precedes the shape, drive a
real Overwrite edit, and run one variant with `--cooperative-interrupt` that is
interrupted by SIGINT while a blinking bar is established. They prove which
requests and renditions reach the terminal, not how an emulator draws them,
and are evidence only once executed. Record the
physical result separately, on KDE Plasma Wayland with Konsole, without
overriding `TERM`:

1. Record the Konsole version, `echo $TERM` and `infocmp -x | grep -E 'Ss|Se'`.
2. Run [lesson 14](../../../protos/tutorials/19-terminal-and-ui/14-managed-caret.protos)
   with the ncursesw/libc grants. With Up, step through `bar`,
   `barUnderline`, `blinkingBar` and `block`; confirm each shape, that
   `barUnderline` underlines only the cell under the bar, that the caret on
   `界` covers its first cell and that Down hides it.
3. Run the [managed editor example](../../../protos/examples/ui/managed-editor.protos):
   confirm Insert toggles INS/OVR and bar/block, and which of Shift+arrows,
   Shift+Home/End, Undo and Redo the terminal actually delivers.
4. Exit with Escape, and once more with Ctrl+C in another run; confirm the
   normal cursor shape and visibility are restored at the shell prompt.

Widgets never publish the cursor. `std:ui/terminal` presentations created
with `caret:` answer `caret()` descriptors that the owner passes to its single
`present(cursor:)`; see the [UI guide](ui.md#rich-editing-and-the-managed-caret).

## Reusable desktop on a borrowed Screen

`std:ui/terminal.desktopOn` uses the existing Screen operations and explicitly
selected input profile. It adds no terminal backend, raw output, acquisition,
polling, publication or close operation. See the [desktop guide](ui.md#borrowed-terminal-desktop),
[desktop example](../../../protos/examples/terminal/desktop.protos) and
[non-editor log viewer](../../../protos/examples/ui/log-viewer.protos).
Both examples declare `colorPairs: Terminal.colorPairs()` at acquisition and
select `extendedColors: true` on the desktop. That plan includes the automatic
extended desktop surfaces and composed widget styles as well as the existing
extended widget/editor styles. The desktop borrows without probing color
capability, allocating pairs or changing the Screen's admitted profile.
Omitting the opt-in keeps the historical basic modern desktop; `"plain"`
retains textual state indicators independently of color and reverse. Modern
may lose visual distinctions when both physical styles collapse. The Screen handles
indexed, direct, limited-pair and monochrome rendition as described above.
Both examples select `mouse:"drag",keys:"desktop"`; `--keyboard-only` after
the program path explicitly selects none/basic instead. Acquisition never
silently downgrades. Native F-keys and BackTab may be kept by the emulator;
Escape/arrows/Enter menus provide ordinary keyboard access. Caller clears,
draws once, presents and handles one event, then processes application requests
outside the shared guard and closes in ensure. Resize invalidates input until
redraw; overlays keep exclusive input even while their warning cannot expose
acceptance or cancellation controls. A local ComboBox popup owns input ahead
of its underlying desktop; stale preview is retired without click-through.
The existing Screen and standalone editorOn APIs and custody are unchanged. Supported input still depends on the admitted
terminal/terminfo profile; PTY results are not KDE/Konsole verification.
