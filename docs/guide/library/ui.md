# Semantic widgets and terminal presentation: `std:ui`, `std:ui/terminal`

Use `std:ui` to describe a small form or dialog out of semantic widgets
(labels, buttons, text boxes, check boxes, rows and columns), and
`std:ui/terminal` to show it as a keyboard-only modal dialog or a borrowed
non-modal region in the terminal.

The normative authority is [WIDGETS.md](../../../spec/ui/WIDGETS.md). This
guide explains that contract; neither module adds a Core type or a Prelude
binding.

## Start without a terminal

Widgets are ordinary objects: you can build, read, change and validate a
whole dialog without any terminal or grant, and constructing a Dialog
displays nothing. The authority-free lesson
[`01-semantic-widgets.protos`](../../../protos/tutorials/19-terminal-and-ui/01-semantic-widgets.protos)
runs with plain `bin/protos` and shows widget state, Button results, weights,
frozen child snapshots and validators. Continue with the
[modal dialog lesson](../../../protos/tutorials/19-terminal-and-ui/05-modal-dialog.protos)
and the rest of the [terminal and UI tutorials](../../../protos/tutorials/19-terminal-and-ui/README.md).

## Quick start

A confirmation answers `true` (accepted) or `false` (cancelled). The program
decides what to do with the answer; this one only reports it:

```protos
Terminal: import("std:ui/terminal")

if(Terminal.confirm("Show the release notes?", title: "Release notes")) {
    Terminal.message("You chose to show the release notes.", title: "Confirmed")
}
```

`message(text, title: "Message")` shows one OK target and answers `null`.

A configuration dialog with validation:

```protos
UI: import("std:ui")
TextBox: UI.TextBox
CheckBox: UI.CheckBox
Row: UI.Row
Column: UI.Column
Dialog: UI.Dialog
Terminal: import("std:ui/terminal")

configuration: { host: "localhost"; port: "8080"; secure: false }

host: TextBox("Host", text: configuration.host)
port: TextBox("Port", text: configuration.port)
secure: CheckBox("Use TLS", checked: configuration.secure)

dialog: Dialog("Server", Column(Array(
    Row(Array(host, port), weights: Array(3, 1)),
    secure)), validate: () => {
        problem: null
        if(host.text() == "") { problem = "The host is required" }
        problem
    }, acceptLabel: "Save")

if(Terminal.showModal(dialog)) {
    // The application commits explicitly, only after acceptance.
    configuration.host = host.text()
    configuration.port = port.text()
    configuration.secure = secure.checked()
}
```

Complete programs:
[`protos/examples/ui/confirmation.protos`](../../../protos/examples/ui/confirmation.protos),
[`protos/examples/ui/server-configuration.protos`](../../../protos/examples/ui/server-configuration.protos)
(whose port check admits decimal text only; it is not a complete TCP port
validator) and
[`protos/examples/ui/borrowed-screen.protos`](../../../protos/examples/ui/borrowed-screen.protos)
(a dialog on a Screen the application owns).

## Running

Owned dialogs acquire the controlling terminal through
[`std:terminal/screen`](terminal.md), so the same requirements apply: the
RootActor, a controlling terminal, and the host-authorized system libraries.

```sh
protos --allow-library ncursesw=libncursesw.so.6 \
       --allow-library libc=libc.so.6 program.protos
```

Importing either module does nothing by itself: no library is loaded and no
terminal is touched. The widgets in `std:ui` need no authority at all and can
be created, inspected and changed anywhere.

## Widgets

Widgets are ordinary objects created by calling their prototypes. Invalid
arguments signal an ordinary `Error`; nothing is trimmed or converted. Text
values are Strings without control characters (U+0000–U+001F,
U+007F–U+009F) or the line/paragraph separators U+2028 and U+2029.

| Prototype | Construction | Messages |
|---|---|---|
| `Label` | `Label(text)` (may be empty) | `role()` → `"label"`, `text()`, `setText(value)` → receiver |
| `Button` | `Button(label, action)` | `role()` → `"button"`, `label()`, `activate()` → the action's exact result |
| `TextBox` | `TextBox(label, text: "")` | `role()` → `"textBox"`, `label()`, `text()`, `setText(value)` → receiver |
| `CheckBox` | `CheckBox(label, checked: false)` | `role()` → `"checkBox"`, `label()`, `checked()`, `setChecked(value)`, `toggle()` → receiver |
| `Row` | `Row(children, spacing: "normal", weights: null)` | `role()` → `"row"`, `children()`, `spacing()`, `weights()` |
| `Column` | `Column(children, spacing: "normal", weights: null)` | `role()` → `"column"`, `children()`, `spacing()`, `weights()` |
| `Panel` | `Panel(title, content)` | `role()` → `"panel"`, `title()`, `content()` (exact supplied object) |
| `ProgressBar` | `ProgressBar(value, maximum)` | `role()` → `"progressBar"`, `value()`, `maximum()`, `setValue(value)` → receiver |
| `Dialog` | `Dialog(title, body, validate: null, acceptLabel: "OK", cancelLabel: "Cancel")` | `role()` → `"dialog"`, `title()`, `body()`, `validate()`, `acceptLabel()`, `cancelLabel()` |

Labels, captions and titles of controls must be nonempty, except `Label`
text. Check-box state is exactly `true` or `false`.

`Row` and `Column` keep a frozen copy of the children Array: the children
themselves are the exact objects you passed and stay mutable, but adding to
your original Array later does not change the container. Being inside a
container does not make a widget delegate to it. The same widget may appear
only once in a dialog.

A Button stores its action exactly as given and `activate()` calls it with no
arguments, without rebinding `this`. A Dialog's validator is called the same
way and must answer `null` (valid) or a nonempty single-line message (invalid);
any other answer, including a Future, signals an Error.

A `TextBox` stores any Unicode String within the single-line text domain
above; only terminal typing is limited to ASCII (see below). Static terminal
text (labels, titles, captions and validation messages) is displayed with
full Unicode width measurement and must also be admitted by the Screen
(see [terminal screens](terminal.md)); text the Screen rejects signals its
Error instead of being replaced.

Any ordinary object that answers one of these roles from `role()` and
implements the matching messages can be presented, not only instances of these
prototypes.

## Owned and borrowed presentation

> **`showModal` owns, `showOn` borrows.** `showModal(dialog)` opens its own
> Screen and closes it before answering. `showOn(screen, dialog)` draws on
> your Screen, leaves it open and yours, and does not restore what you had
> drawn: recompose your own image after it answers.

- `showModal(dialog)`, `confirm` and `message` **own** their Screen: they
  open it, present, and close it in ordinary `ensure` cleanup, waiting for the
  close before answering, also when your callback signals an Error. A close
  failure is reported as the Screen's own Error. Restoration is not
  guaranteed if the Process is forcibly terminated or native restoration
  itself fails.
- `showOn(screen, dialog)` **borrows** a Screen you already opened. It never
  closes it and does not restore what was drawn before; you keep it open and
  must not use it yourself while the dialog runs. Do not call `showModal`,
  `confirm` or `message` while you hold an open Screen: they would try to
  acquire a second one. The
  [borrowed Screen example](../../../protos/examples/ui/borrowed-screen.protos)
  draws an application screen, presents a dialog with `showOn`, then
  recomposes and closes its Screen in its own `ensure`.

The Actor shares one guard across modal calls and each regional operation.
Reentrant or overlapping calls (including from suspended callbacks) signal an
Error. Inactive regional presentations hold no guard and can coexist.

## Modern and plain appearance

Every presentation function except `editorOn` accepts `appearance: "modern"`
(the default) or `appearance: "plain"`; any other value, including `"Plain"`
or `" plain"`, signals an ordinary Error inside the guard before any widget is
built, structure is read or a Screen is acquired:

```protos
Terminal.confirm("Delete the draft?")                       // modern
Terminal.confirm("Delete the draft?", appearance: "plain")  // historical ASCII
regional: Terminal.presentationOn(screen, content, appearance: "plain")
```

| | Plain | Modern |
|---|---|---|
| Button | `" [ Go ] "`, focused `">[ Go ]<"`, disabled `"![ Go ]!"` | `" [ Go ] "`, focused `" > Go < "`, disabled `" ( Go ) "` |
| Panel border | `+ - \|` | `┌ ┐ └ ┘ ─ │`, or `+ - \|` when refused |
| ProgressBar | `[====----]  50%` | `[████░░░░]  50%`, or `=`/`-` when refused |
| Initial colors | none | cyan Panel, ProgressBar and dialog title; green checked CheckBox; reverse focus |

A Button always reserves the width of its widest eligible form, so focus and
enablement never move the layout. CheckBox and TextBox markers (`>[x]`, `|`)
are the same in both appearances, and every state stays readable without color
or reverse video.

Modern box and progress decorations are chosen independently and lazily, the
first time a Panel or ProgressBar is measured: each glyph is probed in order
with `screen.textWidth(glyph, allowUnsupported: true)`, and the first glyph
that is not exactly one cell selects that family's ASCII form. Probing Errors
propagate; nothing is cached until a probe sequence completes. Your own text is
never probed or replaced: titles, labels and captions are measured whole with
strict `textWidth(text)` and an unsupported one signals the Screen's Error.

Plain needs only the structural Screen operations `size`, `textWidth(text)`,
`clear`, `put(row, column, text)`, `present`, `nextEvent` and `close`, so a
Screen-shaped object offering just those works with `showOn(..., appearance:
"plain")`. Screen custody is unchanged in both appearances: owned functions
open and close their Screen; borrowed ones never do.

## Layout

The dialog shows its title on the first row, the body below it, the Accept and
Cancel buttons on the footer row just above the status line, and the status
line on the last terminal row. The body gets all rows in between, so Column
`weights` can share the extra height.

`Row` lays children out horizontally and `Column` vertically, with one empty
cell between them (`spacing: "normal"`) or none (`spacing: "none"`). Each
widget has a natural and a minimum size; text boxes can shrink down to a short
viewport. When there is less room than the natural size, the shrinkable
widgets give up space proportionally. When there is more, the extra space goes
only to children with positive `weights`, in proportion to them;
`weights: Array(3, 1)` gives the first child three quarters of the surplus.
Without weights the extra space stays empty.

If the terminal is too small for the dialog, a warning starting with `!` is
shown instead. Resize the terminal to continue, or press Escape to cancel.

## Keyboard

| Key | Effect |
|---|---|
| Tab, Down | next control |
| Up | previous control |
| Left, Right | move the cursor in the focused text box |
| Backspace | delete the character before the cursor |
| Space | type a space in a text box, toggle a check box, press a button |
| Enter | press a button, toggle a check box, accept from a text box |
| Escape | cancel (or dismiss a message) |

The focused control is marked with `>` and the text cursor with `|`, so the
dialog is usable on a monochrome terminal. There is no mouse support.

**Typing is limited to printable ASCII** (space to `~`) in this first
terminal version. Other characters are not inserted and a status message says
so. A text box whose current text is not printable ASCII cannot be presented:
the presentation signals an Error instead of altering it.

## Validation and committing

Accepting (Enter on a text box or the Accept button) calls the dialog's
validator once. A message keeps the dialog open and is shown on the status line
until the next edit or acceptance attempt; `null` closes it with `true`.
Cancel and Escape answer `false` without validating.

The dialog edits your widgets directly; it never copies, commits or undoes
anything. Treat the widget values as a draft and copy them into your
application state only after a `true` result, as in the example above. After
Cancel the widgets keep whatever was typed.

Button actions run when pressed; their result is ignored, a returned Future is
not awaited, and pressing a Button never closes the dialog. Errors signaled by
actions or validators leave the dialog (the terminal is restored for owned
presentations) and reach your code unchanged.

## Waiting for input

While a dialog waits for a key it polls the terminal synchronously. Other Tasks
of the same Actor are not guaranteed to make progress during that time.

## Scope

This version is deliberately small: one terminal backend, keyboard only, no
scrolling, no multi-line text, no tables or trees, and no full Unicode
editing. Browser and other graphical backends are not part of it.

## Borrowed non-modal regions

`Terminal.presentationOn(screen, content)` preflights structure without touching
Screen and returns a fresh ordinary presentation. It draws no Dialog, footer or
status row. The [regional example](../../../protos/examples/ui/regional-presentation.protos)
and [lesson 07](../../../protos/tutorials/19-terminal-and-ui/07-regional-presentation.protos)
show explicit Screen custody and a single application event loop.

- `draw(row, column, height, width)` validates a contained positive rectangle,
  measures all complete fixed text and answers `false` on no-fit without writing.
  Success fills just that rectangle with default spaces and draws its content.
- `handle(event)` consumes navigation, ASCII editing or activation and returns
  a Boolean. It draws nothing. Draw successfully before handling input; resize,
  changed Screen size or no-fit invalidates interaction until another draw.
- `setEnabled(button, boolean)` changes local Button enablement by exact identity.
  Disabled Buttons are visibly marked and skipped by focus navigation.
- `setStyle(widget, foreground: "default", background: "default", reverse: false)`
  sets that drawable member's complete local Screen style. Palette and Boolean
  validation precede mutation; style never inherits. Panel styles affect its
  border/title only. Rows and Columns cannot be styled. An explicit style
  replaces the modern initial style completely; `presentation.setStyle(widget)`
  resets that widget to an explicit neutral style (for example a Button that
  should not show reverse focus), and the entry is kept rather than removed.
- `measure()` answers a fresh frozen object with exactly `minimumWidth`,
  `minimumHeight`, `naturalWidth` and `naturalHeight`. It reads current widget
  state and admits all text like `draw`, but never queries the Screen size,
  writes cells, presents, polls, closes, invokes callbacks or changes focus,
  and it neither creates nor invalidates the geometry of a previous `draw`.
  Only `draw` makes a presentation interactive.

Choose among finite alternatives from their measured minima, rely on the
Boolean answered by `draw`, and let only the presentation of a published frame
receive events. You own the frame boundary:

```protos
published = null                     // invalidated before composing
size: screen.size()
screen.clear()
candidate: null
for(option in Array(wide, compact)) {
    if(candidate === null) {
        extent: option.measure()
        if((extent.minimumWidth <= size.columns) && (extent.minimumHeight <= size.rows)) {
            if(option.draw(0, 0, extent.minimumHeight, size.columns)) { candidate = option }
        }
    }
}
screen.present()
published = candidate                // events go only to `published`, if any
```

The [regional example](../../../protos/examples/ui/regional-presentation.protos)
uses this pattern with a plain fallback and invalidates `published` on resize.

The caller clears, presents, polls and closes Screen. Regional operations never
perform those actions. Two presentations can share widgets while keeping distinct
focus, styles and enablement. A write inside a region may clear the outside half
of an existing wide glyph crossing its boundary, under Screen's normal overwrite
rules. Arrange regions accordingly; no special clipping or rollback is added.

`Panel` retains its exact content. `ProgressBar` uses exact unbounded Integers:
`maximum >= 0`, `0 <= value <= maximum`. Maximum has no mutator; zero maximum
means completed empty work. A frozen progress widget cannot update its own slot;
freezing a Panel does not freeze its child. Progress is displayed with ASCII fill,
empty cells and an Integer percentage, at minimum width eight.

Regional keys share the dialog's focus and editing engine: Tab/Down advance,
Up retreats with wrap; Enter/Space activate Buttons or CheckBoxes. TextBox Space
inserts, Left/Right move, Backspace erases. Enter on TextBox and Escape do nothing
regionally. No targets is valid. Button Future results are ignored without waiting;
Errors, cancellation and non-local returns propagate unchanged.

## Ordinary Editor model

`std:ui/editor` exports only `Editor`. It is independent of Screen and is not
a registered widget. `Editor(text: "")` preserves exact text, including controls,
BOM and mixed line terminators. Its methods are `text`, `revision`, `selection`,
`select(anchor,caret)`, `replaceSelection(text)`, `undo` and `redo`.

```protos
Model: import("std:ui/editor")
Editor: Model.Editor
editor: Editor("ae\u{301}")
editor.select(1, 3) // scalar offsets, both actual grapheme boundaries
editor.replaceSelection("界")
editor.text()       // "a界"
editor.undo()       // true; restores exact text and the prior selection
editor.redo()       // true
editor.revision()   // 3; content revisions never go backwards
```

Selection snapshots are fresh frozen `{anchor,caret}` records. Reversed selections
are preserved. Replacement is one undo unit, including a large insertion; when
it joins graphemes, the caret advances to the first real boundary at or after
the insertion end. Equal resulting text only collapses selection, retaining redo.
Domain/limit errors leave all model state intact. Uninitialized descendants do
not inherit another Editor's state; freezing follows ordinary object rules.

Text is limited to 1,048,576 UTF-8 payload octets inclusive. Combined undo/redo
retain at most 128 inverse changes and 4,194,304 octets of removed/inserted
payload; oldest undo entries are evicted. History does not store document copies.
A real U+FEFF is preserved and counts against these limits.

## Borrowed editor presentation

`Terminal.editorOn(screen,editor)` returns only
`draw(row,column,height,width,focused:true)` and `handle(event,extend:false)`.
It shares the existing presentation guard. Draw needs at least two rows and four
columns; no-fit disables interaction without drawing. Caller owns focus, polling,
global clear, present and close. A resize requires a new successful draw.

The viewport scrolls without wrapping, renders whole graphemes, expands tabs to
four-cell stops, shows position and reverse selection/caret, and projects unsupported
clusters as `?` only when opt-in Screen measurement returns null. Model text stays
exact. Canonical highlighting covers the whole document, cached per revision;
LexerLimitError selects explicit plain mode, while other failures propagate.

Open Screen with `keys: "editing"` for native Home/End/Delete/PageUp/PageDown.
Arrows move by graphemes; vertical/page navigation keeps a visual column.
Home/End use logical line edges, Backspace/Delete remove whole graphemes,
Enter uses the first existing line terminator (otherwise LF), and Tab inserts HT.
The caller can pass `extend:true` to keep anchor during navigation; the presentation
infers no modifiers and introduces no application shortcuts.

See the [minimal editor example](../../../protos/examples/terminal/editor.protos)
and lessons [08](../../../protos/tutorials/19-terminal-and-ui/08-editor-model.protos)
and [09](../../../protos/tutorials/19-terminal-and-ui/09-editor-presentation.protos).
