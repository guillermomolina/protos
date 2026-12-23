# Semantic widgets and terminal presentation: `std:ui`, `std:ui/terminal`

Use `std:ui` to describe a small form or dialog out of semantic widgets
(labels, buttons, text boxes, check boxes, rows and columns), and
`std:ui/terminal` to show it as a keyboard-only modal dialog or a borrowed
non-modal region or desktop in the terminal.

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
values used as fixed labels, titles and status messages are Strings without
controls (U+0000–U+001F, U+007F–U+009F) or line/paragraph separators
U+2028 and U+2029. TextBox values and option labels instead retain raw
semantic Strings.

| Prototype | Construction | Messages |
|---|---|---|
| `Label` | `Label(text, severity: null)` (text may be empty) | `role()` → `"label"`, `text()`, `setText(value)` → receiver, `severity()`, `setSeverity(value)` with `null`, `"error"`, `"warning"` or `"info"`: modern colors the text, plain adds `Error: `, `Warning: ` or `Info: ` |
| `Button` | `Button(label, action, enabled: true)` | `role()` → `"button"`, `label()`, `enabled()`, `setEnabled(value)`, `activate()` → the action's exact result, or `null` when disabled |
| `TextBox` | `TextBox(label, text: "")` | `role()` → `"textBox"`, `label()`, `text()`, `setText(value)` → receiver |
| `CheckBox` | `CheckBox(label, checked: false, enabled: true)` | `role()` → `"checkBox"`, `label()`, `checked()`, `setChecked(value)`, `toggle()` → receiver, `enabled()`, `setEnabled(value)` |
| `Row` | `Row(children, spacing: "normal", weights: null)` | `role()` → `"row"`, `children()`, `spacing()`, `weights()` |
| `Column` | `Column(children, spacing: "normal", weights: null)` | `role()` → `"column"`, `children()`, `spacing()`, `weights()` |
| `Panel` | `Panel(title, content)` | `role()` → `"panel"`, `title()`, `content()` (exact supplied object) |
| `ProgressBar` | `ProgressBar(value, maximum)` | `role()` → `"progressBar"`, `value()`, `maximum()`, `setValue(value)` → receiver |
| `Dialog` | `Dialog(title, body, validate: null, acceptLabel: "OK", cancelLabel: "Cancel")` | `role()` → `"dialog"`, `title()`, `body()`, `validate()`, `acceptLabel()`, `cancelLabel()` |

Fixed labels, captions and titles of controls must be nonempty, except
`Label` text and the optional headings of the selection widgets. Check-box state is exactly `true` or `false`.

`Row` and `Column` keep a frozen copy of the children Array: the children
themselves are the exact objects you passed and stay mutable, but adding to
your original Array later does not change the container. Being inside a
container does not make a widget delegate to it. The same widget may appear
only once in a dialog.

A Button stores its action exactly as given and `activate()` calls it with no
arguments, without rebinding `this`. A Dialog's validator is called the same
way and must answer `null` (valid) or a nonempty single-line message (invalid);
any other answer, including a Future, signals an Error.

A `TextBox` stores any exact semantic String, including programmatic controls.
It is a single-visual-line field, not a multiline editor. Fixed labels, titles,
captions and validation messages still require complete strict Screen admission.
Raw field values and option captions use the reversible projection described
below instead of changing their underlying data.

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
| Button | `" [ Go ] "`, focused `">[ Go ]<"`, disabled `"![ Go ]!"` | `"   Go   "` with complete normal, focused, pressed or disabled style |
| TextBox | Bracketed editable viewport with textual focus | Distinct value surface without brackets; label stays on the containing surface |
| ComboBox | ASCII arrow and textual focus | Distinct normal/focused value surface including arrow |
| Panel border | `+ - \|` | `┌ ┐ └ ┘ ─ │`, or `+ - \|` when refused |
| ProgressBar | `[====----]  50%` | `[████░░░░]  50%`, or `=`/`-` when refused |
| Initial colors | none | cyan Panel, ProgressBar and dialog title; green checked CheckBox; separate field and button surfaces |

A Button reserves the widest eligible complete face, so focus and enablement
never move the layout. Actual pointer capture can show a pressed state;
keyboard activation does not invent one. Modern leaves redundant focus
punctuation blank but retains meaningful check and caret marks. Modern field
labels remain on the surrounding surface while the editable TextBox and
noneditable ComboBox value faces have their own normal and focused styles.
Plain keeps
textual state indications independently of color and reverse. Modern is
color-first: if physical colors and reverse collapse, some states may look
alike. There is no automatic switch of appearance.

Modern box and progress decorations are chosen independently and lazily, the
first time a Panel or ProgressBar is measured: each glyph is probed in order
with `screen.textWidth(glyph, allowUnsupported: true)`, and the first glyph
that is not exactly one cell selects that family's ASCII form. Probing Errors
propagate; nothing is cached until a probe sequence completes. Choice arrows,
radio marks and desktop chrome use the same family admission rule. Fixed
application captions are measured whole with strict `textWidth(text)`; raw
field values and option captions can use representability probes for complete
graphemes without modifying their stored data.

Plain rendering uses the neutral three-argument `put` unless an explicit
regional style is supplied. Raw-data projection can additionally need
`textWidth(text, allowUnsupported: true)` in either appearance; a structural
Screen used for Unicode fields or option captions must implement that query. Screen custody is unchanged in both appearances: owned functions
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
| Tab | next control |
| BackTab (when supplied) | previous control |
| Up, Down | selection navigation when focused on a choice; otherwise previous/next control |
| Left, Right | move the text cursor by one complete grapheme |
| Home, End | move the text cursor to the beginning/end |
| Backspace, Delete | remove the complete grapheme before/after the cursor |
| Space | type a space in a text box, toggle a check box, press a button |
| Enter | press a button, toggle a check box, accept from a text box |
| Escape | cancel (or dismiss a message) |

Owned dialogs acquire the existing `keys: "editing"` profile. Modal and
regional presentations remain keyboard-only; borrowed desktop additionally
supports existing mouse events. Escape and Tab first cancel an open ComboBox
popup; Tab then traverses focus once.

TextBox accepts the exact scalar delivered by a Screen text event. Combining
sequences are edited as whole graphemes, and external replacements clamp the
caret to a real boundary. Tab and Enter remain commands, not newline input.
Programmatic raw backslash is shown doubled; forbidden controls and refused
or non-one-/two-cell graphemes are shown as lowercase `\u{hex}` tokens.
Typing that spelling never decodes an escape. A clipped token is only a
visual projection: `text()` always answers the exact raw value. A generic
TextBox has no byte limit; FileChooser imposes its own Name limit.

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

Modal and regional presentations remain keyboard-only and admit the finite
selection widgets and Separator. The editor and desktop sections below add
multiline editing and independent viewport scrolling; FileChooser is a
whole desktop-overlay root only. Tables, trees and browser/graphical backends are outside
these contracts.

## Borrowed non-modal regions

`Terminal.presentationOn(screen, content)` preflights structure without touching
Screen and returns a fresh ordinary presentation. It draws no Dialog, footer or
status row. The [regional example](../../../protos/examples/ui/regional-presentation.protos)
and [lesson 07](../../../protos/tutorials/19-terminal-and-ui/07-regional-presentation.protos)
show explicit Screen custody and a single application event loop.

- `draw(row, column, height, width)` validates a contained positive rectangle,
  measures all complete fixed text and answers `false` on no-fit without writing.
  Success fills just that rectangle with default spaces and draws its content.
- `handle(event)` consumes navigation, grapheme editing or activation and returns
  a Boolean. It draws nothing. Draw successfully before handling input; resize,
  changed Screen size or no-fit invalidates interaction until another draw.
- `setEnabled(button, boolean)` changes local Button enablement by exact identity.
  Disabled Buttons use the selected appearance and are skipped by focus navigation.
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

Regional keys share the dialog's focus and editing engine: Tab advances,
BackTab retreats when supplied, and Up/Down navigate focused choices or
otherwise traverse focus. Enter/Space activate Buttons or CheckBoxes.
TextBox shares grapheme editing. Enter on a regional TextBox is unhandled;
Escape is unhandled unless a local ComboBox popup owns it. No targets is valid. Button Future results are ignored without waiting;
Errors, cancellation and non-local returns propagate unchanged.

## Ordinary Editor model

`std:ui/editor` exports `Editor` and `EditorView`. The Editor model is independent of Screen and is not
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


## Borrowed terminal desktop

`Terminal.desktopOn(screen, menuBar:null, status:null, appearance:"modern",
mode:"tabs", tabs:"horizontal", extendedColors:false)` adds a borrowed
desktop. Existing `showModal`, `showOn`, `presentationOn` and `editorOn`
retain their roles and optional extended-color arguments.
Importing or constructing a desktop performs no Screen call. Semantic objects
are ordinary receiver-local objects; uninitialized descendants cannot access
inherited instance state and frozen receivers cannot mutate their local state.

| Constructor | Protocol |
|---|---|
| `MenuBar(menus)` | `role()` = `"menuBar"`, `menus()` |
| `Menu(label,items,mnemonic:null)` | `role()` = `"menu"`, `label()`, `items()`, `mnemonic()` |
| `MenuItem(label,action,mnemonic:null,key:null,enabled:true)` | `role()` = `"menuItem"`, `label()`, `mnemonic()`, `key()`, `enabled()`, `setEnabled(Boolean)`, `activate()` |
| `Window(title,content,close:null)` | `role()` = `"window"`, `title()`, `setTitle(text)`, `content()`, `closable()`, `requestClose()` |
| `ScrollBar(orientation,extent:0,page:0,offset:0)` | `role()` = `"scrollBar"`, `orientation()`, `extent()`, `page()`, `offset()`, `setRange(extent,page)`, `setOffset(offset)` |
| `EditorView(editor,admitInsertion:null)` from `std:ui/editor` | `role()` = `"editorView"`, `editor()`, `admitInsertion(text)` |

Labels and titles use nonempty single-line text. Menus retain shallow frozen
child snapshots: MenuBar contains Menu children, Menu contains Menu/MenuItem
and horizontal Separator children. A nonempty menu cannot consist solely of
separators; keyboard navigation skips separators.
Mnemonics are null or one ASCII letter/digit, compared case-insensitively among
siblings. Keys are null, `f1` through `f12` except reserved `f6`/`f10`, or
`ctrlA` through `ctrlZ` except `ctrlC`, `ctrlH`, `ctrlI`, `ctrlJ` and `ctrlM`
(shown as `Ctrl+Z`; open the Screen with `controlKeys: true` to receive them);
keys are unique across the full menu. Cycles, repeated widget identities and
malformed structural queries are rejected. Desktop also rejects repeated Editor
model identity, including distinct wrappers in hidden windows. Status permits
only Label/Row/Column. Window/overlay content permits regional roles plus
ScrollBar/EditorView leaves, never nested Window, Desktop, MenuBar or Dialog.
FileChooser is allowed only as the whole overlay root.

MenuItem and Window retain their exact callbacks. Activation/close invokes
once locally with no arguments or receiver rebinding and returns its exact
normal result. Disabled MenuItem answers null without invoking; Window without
close answers null and has no close target. Requesting close never removes,
saves or discards anything. The presentation ignores normal action results,
including Futures. EditorView admission invokes once with the exact proposed
String and requires a Boolean: false consumes without insertion, true inserts
only if model text/revision/selection and eligible target remain unchanged.
Callback effects remain committed, and errors/non-local returns/cancellation
propagate. There is no implicit Future wait.

Desktop operations:

| Operations | Answer |
|---|---|
| `draw(row,column,height,width)`, `handle(event)` | Boolean |
| `windows()` | Fresh frozen membership Array |
| `active()` | Exact Window identity or null |
| `add(window)`, `remove(window)`, `activate(window)` | Desktop receiver |
| `setMode("tabs" or "windows")`, `setTabs("horizontal" or "vertical")` | Receiver |
| `setExtend(view,Boolean)`, `reveal(view)` | Receiver |
| `maximize()`, `restore()` | Receiver |
| `setOverlay(content,accept:null,cancel:null,title:null,defaultButton:null,cancelButton:null)`, `clearOverlay()` | Receiver; a designated default/cancel Button receives Enter/Escape and replaces the `Esc Cancel` hint |
| `arrange("tileHorizontal" or "tileVertical" or "tileGrid" or "cascade")` | Boolean |
| `beginMove()`, `beginResize()` | Boolean |
| `focus(view,part:"content")`, with content/vertical/horizontal | Boolean |

One membership order and active identity serve tabs and windows. Add appends
and activates, activation raises without reordering, and active removal selects
next/previous/null. Unknown removal/activation is an Error. Re-add creates fresh
viewport state. Empty desktop keeps permanent menu/status and New/Quit can
remain application commands. Tabs have bounded whole-item overflow controls;
explicit strip scrolling may hide active without switching it. Vertical tabs
fall back to horizontal then active-only compact content as space shrinks.
The last column of a vertical list is a continuous separator (`│`, or `|` in
plain or when the modern box glyphs are refused) that belongs to no tab. Its
default width is `min(30, floor(workspace / 3))`. Dragging it with the left
button, or `beginResize()` when it is visible (Left/Right one cell, Home/End
limits, Enter confirms, Escape cancels), sets one desktop-wide width of at
least ten cells and at most the workspace minus the active content's minimum;
a smaller terminal limits it temporarily without forgetting it. Otherwise
`beginResize()` resizes the active window as before.
Requested preferences survive. Tiled/cascaded window mode falls back temporarily
to active-only tabs when all windows cannot fit. Window frames are opaque.
In windows mode maximize follows active without forgetting arrangement; maximize
and restore in tabs leave retained maximization unchanged. Free movement/resize
clamps effective geometry while retaining preferred geometry for recovery.
Enter commits keyboard movement, Escape restores the prior arrangement.

Captions are admitted whole and fitted only for desktop chrome with complete
grapheme prefixes plus `~`. Unsupported captions still fail. Legacy fixed text
remains intact. There is no native window or universal ScrollView.

An EditorView shares its exact Editor model/history. Its viewport retains
independent scroll offsets. The horizontal range covers the exact maximum
projected width plus one editable end cell of currently visible logical lines,
**not the whole document**. A long line outside the viewport is not measured
for a global extent. Wheel/track/viewport keys never alter selection, text,
revision or history. Ordinary redraw preserves scroll; caret input, external
selection/revision changes or `reveal(view)` reveal the caret. Normal content
needs three rows/five columns. Its H-1 text rows share the last physical row
between status and the horizontal track; the vertical track occupies the
right column. The status shows full or compact exact position, or `~` when
neither fits. The horizontal track is hidden if fewer than four track cells
remain after status and separator. Compact two-row/four-column content hides
both tracks but keeps keyboard/wheel scrolling and V/H status focus. Physical
track length never changes logical page/extent. An eligible floating resize
corner uses the admitted `◢` or `+` grip, not a second resize target.

Escape opens menus; arrows/Enter and sibling mnemonics reach commands without
F-keys, BackTab or mouse. An application can offer View/Scroll Vertically and
View/Scroll Horizontally that request `focus(view,part:)` outside the guard.
Viewport arrows/page/Home/End scroll, including clamped no-ops; Escape or Tab
returns to editing without insertion. The next Tab in content inserts literal
HT. F6 cycles membership, F10 opens menus and recognized menu F-keys are optional
shortcuts. BackTab traverses visible eligible controls/viewport parts when
recognized. Mouse uses actual press/release/drag reports and Shift, without
inference; matching left click activates controls, wheel moves three, selection
drag clamps to the text viewport. Resize/error/removal cancels capture, and a
late release cannot activate a new target.
Closing an inactive tab requests that exact Window's close callback without
activating it or removing it. Submenus shift upward when their preferred parent
row leaves too little room; small lists remain accessible with ordinary keys.
Removal/re-add and overlay replacement require a new successful draw before
their content can receive programmatic focus or move/resize geometry.

An overlay remains exclusive after resize even when it cannot fit. Its opaque
warning enables no hidden Enter acceptance, F2 action, F6 switching or background
click. Escape invokes cancel only while the actually drawn `Esc Cancel` affordance
fits in a warning-only frame. In a fitting overlay, ordinary Escape invokes
cancel, after returning viewport focus to content when needed; Enter accepts an
EditorView prompt in content focus or a visible focused TextBox when an
explicit accept callback is provided. A titled overlay uses the existing top
frame row and a close control when cancel exists and width permits. Close
requests cancel once, without implicit dismissal. A FileChooser owns its
own submit/cancel; pass neither external callback. Otherwise warning Escape has no
callback effect; further shrink may answer false with
no writes. The same overlay returns when space recovers. No implicit dismissal.

The default `appearance: "modern"` draws the desktop as a modern editor-like
surface from one fixed private policy: a black workspace, a blue menu bar whose
open heading and selected entry use black on cyan across the whole entry, opaque
menu boxes, a tab band where the active tab is blue, opaque window bodies with a
solid title band (blue for the active window, its frame cyan), a blue desktop
status row, a black editor gutter and a blue editor status row. Scrollbars,
generic and EditorView alike, draw the track with `░` and the thumb with `█`
when the terminal can show those glyphs as one cell each, and `-`/`=` otherwise;
a range that cannot scroll shows no thumb. Desktop behavior remains shared;
FileChooser has explicit compact modern spacing described below.
`appearance: "plain"` keeps the neutral ASCII desktop.

That is the basic presentation (`extendedColors: false`, the default).
For the extended modern presentation, declare the complete pair plan at Screen
acquisition and opt in on the borrowed desktop:

```protos
screen: Screen.openControlling(mouse: "drag", keys: "desktop",
    colorPairs: Terminal.colorPairs())
desktop: Terminal.desktopOn(screen, menuBar: bar, status: status,
    extendedColors: true)
```

The extended policy uses a dark workspace, opaque content and raised bands,
distinct active/inactive frames, titles and tabs, a continuous sidebar divider,
shared editor semantic colors, active-line gutter labels, status, scrollbars
and overlay surfaces. Widget initial styles compose on their enclosing surface;
the desktop does not introduce a public theme or palette API. The complete plan
is fresh, frozen, deduplicated and bounded to 256 declarations, including
automatic desktop pairs. A borrowed desktop never probes color capability or
reopens the Screen. If a pair cannot be established, the Screen applies its
[bounded degradation](terminal.md#declaring-color-pairs-before-acquisition).
`appearance: "plain"` ignores the extended-color choice. Exact terminal shades
and direct RGB availability depend on the admitted profile and pairs.

Plain retains active `*`, menu `[...]`, `>` and `!` indications. Modern uses
complete active, selected, disabled, mnemonic and pressed styles, and grouped
maximize/restore and close glyphs (`×`, `□`, `▣`, or the complete ASCII
family). Floating windows, menus and overlays may have clipped opaque shadows
that consume pointer input without click-through. Modern overlay borders
share the content background, with a distinct line foreground and a separate
title band where present. Titled modern overlays leave one blank row below the
title and one blank column before the right border when space allows. Modern menus accent the
first visible matching ASCII mnemonic grapheme or show a measured optional
hint; plain uses the hint when it fits. The divider adjustment and exact
no-fit warnings remain meaningful. Modern does not promise that every visual
state survives physical style collapse. Choose plain explicitly when needed.
The private extended palette targets logical text contrast of 4.5:1 and
meaningful control-boundary contrast of 3:1, not physical terminal guarantees.

All desktop operations share the existing Actor-local presentation guard.
Reentry, including another presenter during explicit callback suspension, signals
Error. Callbacks record application requests; execute desktop mutations only
**after handle returns**. Consumed input invalidates event eligibility until
redraw, while compatible geometry remains available for menu-requested arrange,
move/resize and focus. Caller owns clear/draw/present/poll and ensure-close.

Run the [complete desktop example](../../../protos/examples/terminal/desktop.protos)
with explicit library grants, adding `--keyboard-only` after its path to select
mouse none/basic keys. Otherwise it requests drag/desktop and refuses unsupported
profiles without automatic downgrade. Both runnable desktop examples declare
`Terminal.colorPairs()` and select `extendedColors: true`. They demonstrate independent models,
close requests, both tab orientations, windows, arrangements, maximize/restore,
move/resize, keyboard scroll focus and a modal overlay. Lessons
[10](../../../protos/tutorials/19-terminal-and-ui/10-terminal-desktop.protos) and
[11](../../../protos/tutorials/19-terminal-and-ui/11-scrollable-content.protos)
contain standalone SOURCE implementations of the corresponding examples.
They do not import files outside their direct-file source root.

## A generic scrollbar without an Editor

This complete small program owns the Screen; the ordinary scrollbar's offset
selects a row of bounded data. No document model, observer or private module is
needed. Run with the same ncursesw/libc grants. Left/right/Home/End or wheel
change the range; Escape opens File/Quit.

```protos
UI: import("std:ui")
Terminal: import("std:ui/terminal")
Screen: import("std:terminal/screen")
Label: UI.Label
Column: UI.Column
Window: UI.Window
ScrollBar: UI.ScrollBar
MenuBar: UI.MenuBar
Menu: UI.Menu
MenuItem: UI.MenuItem
rows: Array("First", "Second", "Third").freeze()
range: ScrollBar("horizontal", extent: rows.size(), page: 1)
label: Label(rows[0])
quit: false
bar: MenuBar(Array(Menu("File", Array(MenuItem("Quit", () => { quit = true })))))
screen: Screen.openControlling(mouse: "drag", keys: "desktop",
    colorPairs: Terminal.colorPairs())
(() => {
    desktop: Terminal.desktopOn(screen, menuBar: bar, extendedColors: true)
    desktop.add(Window("Rows", Column(Array(label, range))))
    while(!quit) {
        label.setText(rows[range.offset()])
        size: screen.size()
        screen.clear()
        desktop.draw(0, 0, size.rows, size.columns)
        screen.present()
        event: screen.nextEvent(100)
        if(event !== null) { desktop.handle(event) }
    }
}).ensure(() => screen.close().value())
```

The [log viewer](../../../protos/examples/ui/log-viewer.protos) extends this to
an adaptive page of visible labels from a frozen 100-record list with a
vertical scrollbar and explicit first/last menu requests. The page follows
the available desktop height (bounded by the data size); resizing clamps the
offset using the same ScrollBar range. The application rebuilds the label
composition only when the page changes and redraws after input, not on idle
polls. Tab and arrow/page/Home/End keys operate the focused range; wheel and
thumb drag operate directly on its track. Ordinary neighbouring labels do
not automatically forward wheel events. Neither example owns file or save policy.
The [benchmark fixture](../../../protos/benchmarks/ui/Desktop.protos) reports
counts and optional monotonic timings; no performance result is asserted here.
It includes distinct large hidden documents, hidden-model edits/activation and
independent scrolling away from a long-line caret. Screen measurement counts
demonstrate projection scope, not the absence of structural validation work.

## Finite selection and separators

```protos
ListBox: UI.ListBox
ComboBox: UI.ComboBox
RadioGroup: UI.RadioGroup
Separator: UI.Separator

choices: Array("First", { label: "Unavailable"; value: null; enabled: false },
    { label: "First"; value: null; enabled: true })
list: ListBox(choices, label: "Files", change: (event) => event.item.value,
    action: (event) => event.item)
combo: ComboBox(Array("Small", "Large"), selected: 0)
radio: RadioGroup(Array("Read", "Write"), label: "Mode")
```

All three selection widgets accept String shorthand or exact ordinary
`{label,value,enabled}` records. Duplicate labels/values are legal. Each
successful `setItems` creates a fresh frozen Array of fresh frozen records;
values keep their exact identity. `items()` returns that retained Array.
`selectedIndex()` returns null or an enabled zero-based Integer. `select`
and `setItems` are silent; `choose` commits before notifying on a changed
index. Its callback gets a frozen `{items,index,item}` with exact snapshot
and item identity. ListBox `activate()` invokes its independent optional
action on the current selection; no selection means no action. Normal results
are returned unchanged by ordinary operations, ignored by presenters, and
never awaited implicitly. Callback failures do not undo a committed choice.

| Widget | Keyboard and pointer interaction |
|---|---|
| ListBox | Up/Down, Home/End, PageUp/PageDown choose enabled rows without wrap; Enter activates a visible selection; matching click chooses only; scroll does not select |
| ComboBox | Closed arrows/Home/End choose; Enter/Space opens preview; arrows/page keys inspect; Enter commits visible candidate; Escape or outside click cancels; Tab cancels and traverses |
| RadioGroup | Arrows wrap among enabled items, Home/End choose endpoints; Enter/Space chooses first when absent; matching click chooses; no user toggle-off |
| Separator | Passive horizontal or vertical line; horizontal separators may also appear in menus |

A ComboBox popup owns input before underlying controls and menus. Preview
is local, never selectedIndex. Resize, stale snapshot, incompatible geometry
or external selection changes retire it. ListBox renders visible rows only;
RadioGroup displays every option or does not fit. Empty and all-disabled
snapshots remain valid. Regional `setStyle` accepts these four roles and
applies the complete style to the widget's own cells, including a combo popup.
See the [selection form example](../../../protos/examples/ui/selection-form.protos).

## Rich editing and the managed caret

Everything below is opt-in; omitting the new arguments keeps every previous
contract, slot and Screen acquisition.

**Caret preference versus edit mode.** `caret:` (`null`, `"barUnderline"`,
`"bar"` or `"blinkingBar"`) is chosen once per presentation and says how an
inserting caret should look. The insert/overwrite mode belongs to the
presentation holder of each field or editor, starts as insert and toggles with
the `insert` key; a managed overwrite caret uses a `"block"`. Single-line
fields, including the FileChooser Name, have no textual mode indicator or
reserved mode cells; the managed caret alone communicates the mode. Multiline
editors retain `INS`/`OVR` in their status. Only desktops created with `caret:`
answer `caret()`, `setEditMode`
and `editMode`; a plain `desktopOn` keeps its previous surface. Presentations never
publish: `presentationOn`, `editorOn` and `desktopOn` answer `caret()`, and the
owner passes it to `screen.present(cursor:)` on a Screen acquired with
`cursor: "managed"`. `showModal(dialog, caret: "bar")` acquires such a Screen
itself (with `editingKeys: true`); `confirm` and `message` are unchanged.

```protos
screen: Screen.openControlling(keys: "editing", cursor: "managed", editingKeys: true)
view: Terminal.editorOn(screen, editor, caret: "bar", editing: true)
view.draw(0, 0, rows, columns)
screen.present(cursor: view.caret())
```

**Model versus history.** `TextBox(label, text, editing: true)` owns its exact
text, grapheme selection, revision and bounded undo/redo, exactly like the
Editor (`Editor.replaceRange(start, end, text)` replaces an explicit range
without selecting it). The separate `history:` argument and `setHistory` hold
a committed-entry history that the application supplies: Down opens it, Enter
recalls one entry as a single replacement without accepting the dialog. Nothing
is recorded when a dialog is accepted, and nothing is persisted or shared.

**Editable EditorViews.** `EditorView(editor, editing: true, admitEdit:)`
routes typing through an optional callback that receives a frozen
`{ start, end, text }` before the change and answers exactly `true` or `false`.
`desktop.setEditMode(view, "overwrite")` and `editMode(view)` control the
holder mode of a registered editable view.

**FileChooser location versus authority.** `FileChooser(..., location:,
editing: true)` takes an absolute location that the application asserts for
display only; the chooser never resolves it and gains no filesystem access.
Without it the rich chooser shows the relative granted directory followed by
`(absolute unavailable)`, with `.` for the granted root. Up depends only on the portable parent of the
granted directory.

**Explicit time versus Timing.** `desktopOn(doubleClickMs: 400)` enables
`handle(event, observedAt:)`. The application samples its own granted Timing
(`timing.monotonicNanoseconds()`) and passes the value; the desktop reads no
clock. Without a sample, clicks behave as before.

**Clipboard versus local history.** Neither the TextBox nor the desktop touches
the clipboard. An application that wants to paste reads `std:clipboard`
explicitly and calls `replaceSelection`; see
[ui/editable-textbox.protos](../../../protos/examples/ui/editable-textbox.protos).

Physical cursor shapes, underline and keys such as Undo, Redo or Shift+Home
depend on the terminal; see [Managed cursor](terminal.md#managed-cursor).

## FileChooser: explicit Path intent, not filesystem access

`FileChooser(mode, directory, entries, action, cancel, name: "")` accepts
`"open"` or `"saveAs"`. `directory` is a genuine portable relative Path.
`entries` is the complete direct-child observation (or null for unavailable),
not a capability. Each entry has exactly `name` and `kind`. A chooser retains
at most 4096 records and 1,048,576 aggregate raw UTF-8 name bytes. It rejects
an oversized observation as a whole; provider enumeration is not bounded by
this widget. Entries are sorted directories, regular, link, other, then by
exact Unicode name. Nonportable names, links and other entries are visible
but disabled for list activation.

The retained `parts()` record contains the same ordinary Up Button, Files
ListBox, Name TextBox, accept Button and Cancel Button throughout its life.
`snapshot()` returns the exact frozen directory observation; `setDirectory`
replaces that snapshot and resets selection, message and initial Name focus.
Use `setDirectory`, not direct replacement of the exposed list's items.
Root Up is disabled. Modern Up is a three-cell arrow face; the lower action
buttons have a right margin and a blank row below them inside the frame.
Plain keeps its original textual button faces and spacing.
A directory selection copies its exact name plus `/`;
a regular selection copies its exact name. Enter on Files activates the
selected visible item. Enter on Name or the accept Button submits the field.

Name admits at most 1,048,576 UTF-8 payload bytes, with a single additional
final slash marker permitted. Construction and `setDirectory` admit raw
field data within this bound; submission validates portable path grammar
independently. Invalid grammar cannot emit an intent through `submit`; an
over-limit edit is rejected without changing the field. Nonempty valid relative text emits `accept`; one final slash
emits `navigate` for its prefix. No absolute path, upward component,
backslash, colon, NUL, repeated separator, trimming or escape decoding is
permitted in the submission grammar. A typed valid file intent is not rejected
just because a stale listing says it is another kind.

`request(kind,path)` and `submit()` invoke the exact action with frozen
`{kind,path,snapshot}`; `cancel()` invokes its zero-argument callback.
`message()`/`setMessage(value)` expose a diagnostic. Nothing automatically
closes the overlay. Install with `desktop.setOverlay(chooser)` (or a title
only); the chooser owns both callbacks.

The application enumerates with its explicit Filesystem outside the desktop
guard, records requests from callbacks, verifies the exact current session
and snapshot, and processes them after `handle`. On failed navigation retain
the last admitted observation and show a diagnostic. Initial failure can use
null entries. The [file chooser example](../../../protos/examples/ui/file-chooser.protos)
shows this protocol with a real explicit grant, reports the final Path intent,
and never opens, creates or overwrites a file. An actual editor must still
check current authority and kind, activate an already-open exact Path first,
use bounded reads and exclusive new-target publication for Save As. An intent
is not an existence guarantee or authorization to overwrite.
