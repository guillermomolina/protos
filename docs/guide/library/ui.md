# Semantic widgets and terminal dialogs: `std:ui`, `std:ui/terminal`

Use `std:ui` to describe a small form or dialog out of semantic widgets
(labels, buttons, text boxes, check boxes, rows and columns), and
`std:ui/terminal` to show it as a keyboard-only modal dialog in the terminal.

The normative authority is [WIDGETS.md](../../../spec/ui/WIDGETS.md). This
guide explains that contract; neither module adds a Core type or a Prelude
binding.

## Quick start

A confirmation answers `true` (accepted) or `false` (cancelled):

```protos
Terminal: import("std:ui/terminal")

if(Terminal.confirm("Delete the temporary files?", title: "Clean up")) {
    Terminal.message("The temporary files were deleted.", title: "Done")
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
[`protos/examples/ui/confirmation.protos`](../../../protos/examples/ui/confirmation.protos)
and
[`protos/examples/ui/server-configuration.protos`](../../../protos/examples/ui/server-configuration.protos).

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

- `showModal(dialog)`, `confirm` and `message` **own** their Screen: they
  open it, present, and close it in ordinary `ensure` cleanup, waiting for the
  close before answering, also when your callback signals an Error. A close
  failure is reported as the Screen's own Error. Restoration is not
  guaranteed if the Process is forcibly terminated or native restoration
  itself fails.
- `showOn(screen, dialog)` **borrows** a Screen you already opened. It never
  closes it and does not restore what was drawn before; you keep it open and
  must not use it yourself while the dialog runs.

Only one presentation can run at a time in an Actor; starting another one
(for example from a Button action) signals an Error.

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
