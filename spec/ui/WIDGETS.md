# Protos Semantic Widgets and Terminal Presentation v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-14

This document is the single normative owner of the ordinary Standard Library
MODULEs `std:ui`, `std:ui/editor` and `std:ui/terminal` (D290-C1-R1, D293-C1-R1, D295-C1-R1). `std:ui` defines nine
minimal legacy widgets and the additive desktop widgets of D300-C1-R2. `std:ui/terminal` presents a widget
composition as a keyboard-only modal dialog or a borrowed non-modal region on a terminal Screen
(`../io/TERMINAL.md`).

None of these MODULEs adds a Core type, a Prelude binding, a terminal control
protocol, a Screen operation or native authority. Existing contracts are not
redefined here: object construction and invocation (`../semantics/CALLABLES.md`),
the object model and reflection (`../semantics/OBJECT_MODEL.md`), Strings,
Arrays, IdentityMap and equality (`../semantics/VALUES_AND_COLLECTIONS.md`),
Errors and `ensure` (`../semantics/ERRORS.md`,
`../semantics/EXECUTION_AND_CONTROL.md`), Futures and suspension
(`../concurrency/FUTURES_AND_TASKS.md`), Actors (`../concurrency/ACTORS.md`),
and the Screen, its acquisition, events, measurement, clipping and close
(`../io/TERMINAL.md`).

Sections marked *Presentation policy* describe private choices of the
terminal presentation that conforming programs must not depend on.

---

## 1. Module surfaces

```protos
UI: import("std:ui")
Terminal: import("std:ui/terminal")
```

`std:ui` exports exactly:

```text
Label  Button  TextBox  CheckBox  Row  Column  Dialog  Panel  ProgressBar
MenuBar  Menu  MenuItem  Window  ScrollBar
```

`std:ui/terminal` exports exactly:

```text
confirm(text, title: "Confirm", appearance: "modern", extendedColors: false)  -> Boolean
message(text, title: "Message", appearance: "modern", extendedColors: false)  -> null
showModal(dialog, appearance: "modern", extendedColors: false)                -> Boolean
showOn(screen, dialog, appearance: "modern", extendedColors: false)           -> Boolean
presentationOn(screen, content, appearance: "modern", extendedColors: false)  -> ordinary presentation object
editorOn(screen, editor, extendedColors: false)                               -> ordinary editor presentation object
desktopOn(screen, menuBar: null, status: null, appearance: "modern",
          mode: "tabs", tabs: "horizontal", extendedColors: false)  -> ordinary desktop object
colorPairs(appearance: "modern")                                              -> frozen Array
```

The optional `appearance` argument (D295-C1-R1, §6.4) admits exactly the
Strings `"modern"` (the default) and `"plain"`. `editorOn` has no appearance
argument. The optional `extendedColors` argument (D301-C1-R1, §7.9) admits
exactly the Booleans `true` and `false` (the default); it is validated with the
other arguments inside the guard, before any construction, preflight or
acquisition.

`std:ui/editor` exports exactly `Editor` (§11) and `EditorView` (§13).

No other public member exists. Importing any of these MODULEs is admitted in every
Actor, is cached under the ordinary MODULE rules (`../semantics/MODULES.md`),
loads no native library, acquires no terminal and grants no authority.
`std:ui` does not depend on `std:ui/terminal` or on `std:terminal/screen`.

Prototype extraction is ordinary slot access:

```protos
Label: UI.Label
label: Label("Hello")
```

## 2. Common domains

All domain violations signal an ordinary `Error`. No value is normalized,
trimmed, converted or replaced.

- **Text.** A text value is a semantic String (`String.recognizes`) containing
  no scalar in U+0000–U+001F, U+007F–U+009F, U+2028 or U+2029. Where this
  document says *nonempty text*, the empty String is also rejected.
- **Boolean.** Exactly canonical `true` or canonical `false`; truthiness is
  never consulted.
- **Children.** A genuine standard Array (`Array.recognizes`).
- **Spacing.** Exactly `"none"` or `"normal"`.
- **Weights.** Canonical `null`, or a genuine Array with exactly one
  nonnegative exact Integer (`Integer.recognizes`) per child. Integers are
  unbounded; no host width limit applies.
- **Callbacks.** A value accepted by the ordinary structural invokability
  validation of the standard Array traversal (`../semantics/VALUES_AND_COLLECTIONS.md`,
  Standard Array iteration). Admission never invokes the callback and performs
  no arity check.

## 3. Widget prototypes

Each prototype's immediate delegation parent is `Object`. Construction is the
ordinary inherited invocation `call` → `construct` → `init`
(`../semantics/CALLABLES.md`) with ordinary positional, named and default
parameter semantics. Every argument is validated before any receiver-local
state is created or updated.

State is receiver-local. An inherited accessor or mutator invoked on a
receiver whose own `init` did not establish that state (the prototype itself,
an object-body descendant, or a descendant of an initialized instance) signals
an ordinary `Error`; it never reads or mutates another object's state. Object
bodies do not implicitly invoke `init`. Reflection, overriding, delegation and
aliasing remain ordinary.

There is no common widget superclass, registry or privileged category.
Widgets retain no Screen, presentation, focus, caret or presentation-local viewport state.

### 3.1 Label

```text
Label(text)            text: text, possibly empty
role()        -> "label"
text()        -> String
setText(value) -> receiver
```

### 3.2 Button

```text
Button(label, action)  label: nonempty text; action: callback, not null
role()        -> "button"
label()       -> String
activate()    -> exact normal result of action
```

The exact supplied `action` value is stored. `activate()` retrieves it
without receiver rebinding and invokes it locally with zero supplied
arguments; it is not invoked as a widget method. The normal result is
answered unchanged: it is not wrapped, interpreted, awaited or adopted, even
when it is a Future. Errors and non-local returns propagate unchanged.

### 3.3 TextBox

```text
TextBox(label, text: "")   label: nonempty text; text: text, possibly empty
role()        -> "textBox"
label()       -> String
text()        -> String
setText(value) -> receiver
```

The common TextBox stores any admitted Unicode text. The printable-ASCII
restriction of §7.4 belongs only to the terminal presentation.

### 3.4 CheckBox

```text
CheckBox(label, checked: false)   label: nonempty text; checked: Boolean
role()          -> "checkBox"
label()         -> String
checked()       -> Boolean
setChecked(value) -> receiver
toggle()        -> receiver
```

`toggle()` changes only the receiver's own state.

### 3.5 Row and Column

```text
Row(children, spacing: "normal", weights: null)
Column(children, spacing: "normal", weights: null)
role()      -> "row" | "column"
children()  -> frozen Array
spacing()   -> String
weights()   -> frozen Array or null
```

Construction creates a fresh, independently frozen shallow snapshot of the
children, preserving each exact child identity; later changes to the supplied
Array do not affect it. Weights are snapshotted independently in the same way.
Freezing applies to the snapshot Arrays only, never to the children. Empty
containers are admitted.

There is no attachment, detachment, parent, replacement or structural
mutation operation. Visual containment is not delegation and creates no
relation observable on a child.

### 3.6 Dialog

```text
Dialog(title, body, validate: null, acceptLabel: "OK", cancelLabel: "Cancel")
role()         -> "dialog"
title()        -> String        nonempty text
body()         -> exact supplied body
validate()     -> null or nonempty text
acceptLabel()  -> String        nonempty text
cancelLabel()  -> String        nonempty text
```

`validate` is `null` (absent) or a callback stored by exact reference.
`body` is stored unchanged; its structure is validated by a presentation.

`validate()` answers `null` when no validator is present. Otherwise it
invokes the validator once, locally, with zero supplied arguments and without
receiver rebinding, and admits only these normal results:

- `null`: valid;
- nonempty text: invalid, with that rejection message.

Every other normal result signals an ordinary `Error`, including Booleans,
the empty String, multi-line Strings and Futures; nothing is awaited. Errors
and non-local returns propagate unchanged. `validate()` adds no transaction,
rollback or persistence.

### 3.7 Panel

```text
Panel(title, content)
role()    -> "panel"
title()   -> nonempty text
content() -> exact supplied content
```

Content is retained by exact reference, without validation or mutation during
construction. Presentation validates its structure. A Panel is not focusable;
visual containment changes neither the content nor its delegation.

### 3.8 ProgressBar

```text
ProgressBar(value, maximum)
role()          -> "progressBar"
value()         -> Integer
maximum()       -> Integer
setValue(value) -> receiver
```

Both arguments are exact Integers: `maximum >= 0` and `0 <= value <= maximum`.
The maximum is immutable through this protocol. All validation precedes mutation;
an invalid update leaves the value unchanged. Maximum zero admits only value
zero and denotes 100% complete empty work. A ProgressBar is not focusable.

Both new prototypes use the ordinary receiver-local construction rules above.
Shallow freeze prevents mutation of a frozen ProgressBar's own value slot and
does not freeze a Panel's content. Reflection and overriding remain ordinary;
there is no separate hidden state or privilege.

### 3.9 MenuBar, Menu and MenuItem (D300-C1-R2)

```text
MenuBar(menus)
role() -> "menuBar"
menus() -> frozen shallow Array snapshot

Menu(label, items, mnemonic: null)
role() -> "menu"
label() -> nonempty text
items() -> frozen shallow Array snapshot
mnemonic() -> String or null

MenuItem(label, action, mnemonic: null, key: null, enabled: true)
role() -> "menuItem"
label() -> nonempty text
mnemonic() -> String or null
key() -> String or null
enabled() -> Boolean
setEnabled(Boolean) -> receiver
activate() -> exact normal callback result or null
```

MenuBar accepts only structural Menu children; Menu accepts structural Menu
and MenuItem children. Children are fixed, shallow snapshots as in §3.5.
Validate the entire menu graph before mutation: reject malformed queries,
cycles, repeated semantic identities, duplicate non-null sibling mnemonics
and duplicate non-null keys anywhere in the complete composition.
Mnemonic is null or exactly one ASCII letter/digit; compare ASCII letters
case-insensitively without locale folding. Key is null or exactly `f1` through
`f12`, excluding reserved `f6` and `f10`.

Store the exact non-null ordinary invokable action. Disabled activate answers
null without invoking it. Enabled activate invokes it once locally, with no
arguments or receiver rebinding, answering its exact normal result. No Future
is awaited; abnormal exits propagate. There is no menu mutation, observer,
attachment or registry protocol.

### 3.10 Window (D300-C1-R2)

```text
Window(title, content, close: null)
role() -> "window"
title() -> nonempty text
setTitle(text) -> receiver
content() -> exact supplied object
closable() -> Boolean
requestClose() -> exact normal callback result or null
```

Title uses §2's nonempty single-line text domain. Content is retained exactly;
desktop construction/membership admission validates its structure (§14.2).
Close is null or an exact ordinary invokable retained without rebinding.
Without it closable answers false and requestClose answers null. Otherwise
requestClose invokes it once locally with no arguments, returning its exact
normal result. It never implicitly removes, saves, discards or destroys a
window. Content acquires no Screen, presentation or ownership relation.

### 3.11 ScrollBar (D300-C1-R2)

```text
ScrollBar(orientation, extent: 0, page: 0, offset: 0)
role() -> "scrollBar"
orientation() -> "horizontal" or "vertical"
extent() -> Integer
page() -> Integer
offset() -> Integer
setRange(extent, page) -> receiver
setOffset(offset) -> receiver
```

Orientation is immutable. Extent, page and offset are exact nonnegative
Integers with `offset <= max(0, extent-page)`, without native-width coercion
or Float conversion. One receiver-local immutable range record holds all
three values. Constructor/setOffset reject invalid arguments before mutation.
setRange validates both values then clamps the old offset to the new maximum
and replaces the whole record in one ordinary assignment. No callback,
notification, observer or Screen reference exists.

## 4. Presentation protocol

The legacy modal and regional presentations accept any ordinary object whose `role()` answers a
recognized role and which implements that role's queries; prototype identity
is never consulted. Recognized roles are exactly `label`, `button`,
`textBox`, `checkBox`, `row`, `column`, `panel`, `progressBar` and `dialog`.

| Role | Queries used | Interaction messages used |
|---|---|---|
| `label` | `text()` | — |
| `button` | `label()` | `activate()` |
| `textBox` | `label()`, `text()` | `setText(value)` |
| `checkBox` | `label()`, `checked()` | `toggle()` |
| `row`, `column` | `children()`, `spacing()`, `weights()` | — |
| `panel` | `title()`, `content()` | — |
| `progressBar` | `value()`, `maximum()` | — |
| `dialog` | `title()`, `body()`, `acceptLabel()`, `cancelLabel()` | `validate()` |

Query answers must satisfy the domains of §2–§3. Queries must be
non-suspending and structurally stable during a presentation; this is a
requirement on the objects, not a runtime-enforced guarantee.

## 5. Structural validation

A modal presentation root must answer role `dialog`; `dialog` is permitted
only as a modal root. A regional root is arbitrary content and admits no Dialog. Before anything is drawn the presentation validates the complete
composition and signals an ordinary `Error` for:

- a missing or invalid `role()` answer, or an unknown role;
- a nested `dialog`;
- a repeated object identity anywhere in the composition, including cycles
  and the same object in different branches;
- invalid children, spacing or weights;
- any query answer outside its domain.

Repeated identity is decided by object identity (IdentityMap), never by
customizable equality: distinct objects that are `==` are distinct widgets.

The presentation establishes a private snapshot of identities, roles,
depth-first composition order and container structure. Whenever it re-reads
state (§7.6) it verifies the observed composition against that snapshot and
signals an ordinary `Error` on any difference; it never silently rebuilds,
clones or reparents widgets.

## 6. Terminal layout

The unit is one logical Screen cell. All dimensions and coordinates are exact
Integers.

### 6.1 Measurement

Measurement is bottom-up. Every fixed displayed String (titles, labels,
captions, check-box labels and state indicators, together with any adjacent
decoration they can interact with) is measured as the complete drawable String
with the public `screen.textWidth(text)`; String size is never used as visual
width and Unicode widths are never assumed additive. Fixed strings must fit
intact.

A TextBox measures as its visible label and decoration plus a horizontally
shrinkable viewport whose natural width does not depend on the current text;
its minimum admits at least one editable position and a visible insertion
indicator. Space for a visible, color-independent focus indication is
reserved for every focusable control.

*Presentation policy:* except for the exact strings of §6.4, the
decorations, focus and caret glyphs and the natural viewport width are not
standardized.

Application text (titles, labels, captions, TextBox and CheckBox labels and
status messages) is always admitted whole with the strict one-argument
`screen.textWidth(text)`. It is never substituted, and an admitted visible
prefix never stands in for the complete fixed text. Only the individual
generated decoration glyphs of §6.4 are probed with
`screen.textWidth(glyph, allowUnsupported: true)`.

For a Row the main axis is horizontal; for a Column it is vertical. The
main-axis minimum (natural) extent is the sum of the children's minimum
(natural) main extents plus gaps; the cross-axis extent is the maximum of the
children's cross extents. Spacing `"none"` places no gap and `"normal"` one
cell between adjacent children. An empty container contributes no extent and
no gaps.

### 6.2 Allocation

Allocation is top-down. For a container whose available main-axis extent,
after gaps, is `A`, and whose children have minimum extents `m_i` and natural
extents `n_i`:

1. If `A < Σm_i`, the layout does not fit.
2. If `Σm_i ≤ A < Σn_i`, each child receives `m_i` plus its share of
   `S = A − Σm_i` in proportion to its capacity `c_i = n_i − m_i`.
3. If `A ≥ Σn_i`, each child receives `n_i` plus its share of
   `S = A − Σn_i` in proportion to its explicit weight. Absent weights, or
   weights that are all zero, leave the surplus unused.

Shares in proportion to nonnegative quantities `q_i` with positive total `Q`
are the differences of consecutive cumulative quotients, where `C_k` is the
sum of `q_1 … q_k` in child order and `C_0 = 0`:

```text
share_k = floor(S × C_k / Q) − floor(S × C_(k−1) / Q)
```

computed in exact Integer arithmetic. A child with zero capacity or weight
receives no share. Children are placed in order from the leading edge,
separated by the gaps; cross-axis alignment starts at the leading edge and a
child may use the container's available cross extent. Every child rectangle
lies inside its parent's rectangle. There is no general Unicode fitting,
clipping inside a child rectangle, scrolling container or word wrapping.

### 6.3 Dialog geometry

The dialog occupies the Screen from its top-left cell: a title row, the body,
a footer row holding the Accept and Cancel targets, and one status row
spanning the complete physical width at the last Screen row. The footer row is
immediately before the status row, and the body is allocated every row between
the title and the footer, so root and nested Columns distribute vertical
surplus by their weights (§6.2). The title and
footer captions must fit intact. When any required minimum cannot fit, the
dialog is *undersized* (§7.7).

### 6.4 Appearance (D295-C1-R1)

An appearance argument is validated inside the Actor-local guard (§8.1) before
any widget construction, structural preflight, Screen query or acquisition.
It admits exactly the Strings `"modern"` and `"plain"`; it is never trimmed,
normalized, converted or compared case-insensitively, and every other value
signals an ordinary `Error`. Each modal invocation and each regional
presentation owns one private appearance state; it is not a public prototype,
registry or theme.

Two decoration families are selected independently:

| Family | Modern glyphs, in probe order | Plain glyphs |
|---|---|---|
| Box | `┌ ┐ └ ┘ ─ │` | `+ + + + - \|` |
| Progress | `█ ░` | `= -` |

The roles are top-left, top-right, bottom-left, bottom-right, horizontal and
vertical, and filled and empty. `"plain"` always uses the plain families and
never probes. `"modern"` selects a family lazily, only when structurally
validated content needs it during measurement or drawing, by calling
`screen.textWidth(glyph, allowUnsupported: true)` for each modern glyph in
probe order:

1. the exact Integer `1` proceeds to the next glyph; when every glyph answered
   `1` the modern family is selected;
2. canonical `null`, or any other valid nonnegative Integer, selects the plain
   family immediately, without further probes;
3. any other normal result signals an ordinary `Error`;
4. every operational, argument, foreign, lifecycle or cancellation failure
   propagates unchanged.

A family is retained only after a normally completed selection; a failed or
interrupted probe leaves no committed or partial selection, so a later need
probes again from the first glyph. Construction of a regional presentation
calls no Screen operation. Application-text measurements are never cached.

Buttons and modal footer targets draw exactly these strings, preserving every
literal space; disabled takes precedence over focused:

| State | Plain | Modern |
|---|---|---|
| unfocused | `" [ caption ] "` | `" [ caption ] "` |
| focused | `">[ caption ]<"` | `" > caption < "` |
| disabled | `"![ caption ]!"` | `" ( caption ) "` |

A Button reserves the maximum Screen-measured width of every eligible complete
variant, independently of its current focus and enablement: the unfocused and
focused forms, plus the disabled form in regional presentation. Modal footer
targets need only their enabled forms. CheckBox and TextBox keep their
existing textual state markers, ASCII editing and measurement of their
complete drawable Strings in both appearances. Panel and ProgressBar extents
(§10.1) are identical in both appearances. Generated decorations are drawn
only inside their allocated rectangles. Every focus, enablement, check and
caret state remains distinguishable without color and without reverse video.

## 7. Terminal presentation

### 7.1 Rendering

The plain modal presentation draws only through `size()`, `textWidth(text)`,
`clear()`, `put(row, column, text)` and `present()` of the Screen it was given,
so a structural Screen offering only those operations and `nextEvent` and
`close` suffices. The modern presentation additionally uses
`textWidth(glyph, allowUnsupported: true)` for §6.4 decoration probes and the
existing styled `put(row, column, text, foreground:, background:, reverse:)`
(`../io/TERMINAL.md`). It
recomposes the complete pending image from validated current state, then calls
`present()`. Fixed controls never draw outside their allocated rectangles;
`Screen.put` alone clips at the physical right edge. Focus, the TextBox caret
and both check-box states are visible on a monochrome terminal. A non-null
status message is admitted whole with `textWidth` before the pending image is
cleared or modified, never by its visible prefix only; an inadmissible message
propagates the Screen's Error and is never substituted. The presentation does not depend on colors or reverse video.

Initial styles. `"plain"` draws every cell with the neutral style. `"modern"`
with `extendedColors: false` (the default) uses these initial basic styles,
where every attribute not listed is `"default"` or `false`; `"modern"` with
`extendedColors: true` uses the extended initial styles of §7.9 instead:

| Drawable | Initial style |
|---|---|
| ordinary content (Label, unfocused Button, TextBox, unchecked CheckBox) | neutral |
| Panel border and title | foreground `"cyan"` |
| ProgressBar | foreground `"cyan"` |
| modal title | foreground `"cyan"` |
| checked CheckBox | foreground `"green"` |
| focused Button, TextBox or CheckBox | reverse `true` |
| focused modal footer target | reverse `true` |
| disabled Button | neutral |

Focus takes precedence over checked styling, and a disabled Button stays
neutral. Under the basic styles, status messages, the insufficient-size warning
and unused cells are neutral; under either style set the insufficient-size
warning and unused cells are neutral. Regional style precedence is defined in §10.2.

### 7.2 Focus

Focus targets are, in order, the body's `button`, `textBox` and `checkBox`
widgets in depth-first child order, followed by the built-in Accept and Cancel
targets. The acknowledgement-only `message` presentation has the body targets
followed by one acknowledgement target. Labels and containers are never focus
targets. Initial focus is the first target, and navigation wraps in both
directions. Focus, caret and viewport state are presentation-local.

### 7.3 Events and keys

The presentation consumes exactly the existing Screen events
(`../io/TERMINAL.md` §7); `null` means no recognized event. It recognizes:

| Input | Effect |
|---|---|
| `tab`, `down` | next focus target |
| `up` | previous focus target |
| `left`, `right` | move the focused TextBox caret, clamped; no effect elsewhere |
| `backspace` | delete the scalar before the focused TextBox caret; nothing at the start |
| `escape` | Cancel (dialog) or dismiss (message) |
| text `" "` | insert a space in a TextBox; toggle a CheckBox; activate a Button or footer target |
| `enter` | activate a Button or footer target; toggle a CheckBox; attempt acceptance from a TextBox |
| other text | insert into a focused TextBox (§7.4); otherwise no effect |

Activating a custom Button invokes `activate()` and ignores its normal result,
including a Future; it never accepts or closes the dialog. Other event
categories have no effect.

### 7.4 Terminal editing

The terminal editing domain is exactly printable ASCII U+0020–U+007E; the
empty String is admitted. A TextBox whose current text is outside that domain,
initially or after any programmatic change, makes the presentation signal an
ordinary `Error` when it is read; the text is never removed, replaced or
normalized. A text event outside the domain on a focused TextBox leaves its
text and caret unchanged and shows a fixed ASCII unsupported-input status.

The caret starts at the end of the text, is clamped to the current length
after any external replacement, and is kept visible by moving a horizontal
viewport. Editing is exact scalar insertion and removal through `setText`.
Complete Unicode editing is not provided.

### 7.5 Validation and acceptance

Each acceptance attempt invokes `validate()` exactly once. A `null` result
permits acceptance; the presentation then re-reads all state, verifies the
structure and editing domain (§7.6), recomputes the geometry with
`textWidth` (propagating any domain or Screen Error) and answers `true` only
when the dialog still fits. Otherwise the presentation remains active in
insufficient-size mode (§7.7); that attempt does not validate again, and a
later acceptance attempt validates once more. A nonempty
text result rejects acceptance and is shown on the status row. Cancel and
Escape never invoke `validate()` and answer `false`. A status remains until
the next acceptance attempt or data-editing action (insertion, deletion or
check-box toggle).

The presentation never commits, copies or rolls back application data: widget
state edited during a presentation is ordinary mutable state, including after
Cancel. Application commit is the caller's explicit action after a `true`
result.

### 7.6 Refresh

Current state is re-read and the structure verified before each recognized
event is processed, before each composition and before success is answered.
The presentation recomposes initially and after each recognized event or
normal completion of an application callback. It registers no observers,
intercepts no slots and does not redraw when polling times out.

### 7.7 Insufficient size

While the dialog is undersized the presentation clears the image, draws a
fixed ASCII warning whose first cell is an ASCII marker (visible even on a
1×1 Screen), presents it, draws no control at invalid coordinates and shows no
active Accept target. Only Escape and resize events have an effect; no
application callback is invoked. A resize event re-reads the Screen size and
recomposes; the native geometry is never queried independently.

### 7.8 Event loop

Each wait is one bounded synchronous `screen.nextEvent(timeoutMs)` call
(*Presentation policy:* 500 ms). The presentation uses no timing facility,
thread, Task or Actor. Polling occupies the current Actor execution segment
(`../io/TERMINAL.md` §7.1): no same-Actor progress is promised while a
presentation waits for input, and no cancellation point is introduced.
Explicit suspension performed by an application callback keeps its existing
semantics. Callback Futures are never implicitly awaited.

### 7.9 Extended colors (D301-C1-R1)

`extendedColors: true` selects extended initial styles for the drawables of
§7.1, the editor of §12 and the desktop of §14.9. Where `appearance` is
admitted, extended colors apply only under `"modern"`; `"plain"` stays neutral
with either value. The editor of §12 has no `appearance` argument. The extended styles may use any color of
`../io/TERMINAL.md` §6.1, may distinguish a Panel's border from its title, and
may style the modal status message. Every extended style keeps the textual
and structural indications of focus, checked, disabled, error and caret
state, and reverse remains an independent decoration: no state depends on
color alone. Layout, measurement, clipping, hit regions, events and results
are identical for both values. *Presentation policy:* the concrete extended
colors are private and not normative.

`colorPairs(appearance: "modern")` validates `appearance` inside the guard and
answers a fresh frozen Array of frozen two-element Arrays: the complete set of
`(foreground, background)` declarations used by the extended initial styles of
that appearance, including desktop surfaces and automatic widget styles
composed on them (§14.9). Existing extended declarations retain their order;
additional desktop declarations follow, deduplicated by first occurrence,
within the `colorPairs` limit of
`../io/TERMINAL.md` §2.2, and empty for `"plain"`. It calls no Screen
operation, acquires nothing and requires no native authority. Applications
compose it with their own declarations by ordinary Array construction and
pass the result to `Screen.openControlling(colorPairs:)`.

Owned presenters (§8.2) acquire their Screen with
`Screen.openControlling(colorPairs: colorPairs(appearance))` exactly when
`appearance` is `"modern"` and `extendedColors` is `true`, and with
`Screen.openControlling()` otherwise. Borrowed presenters never acquire or
renegotiate the caller's Screen and do not probe its color capabilities;
ordinary geometry, text-width, drawing and event operations retain their
existing contracts. A Screen opened without the plan
still renders every admitted style with the bounded degradation of
`../io/TERMINAL.md` §6.4, and a structural Screen that rejects an extended
style propagates its own Error unchanged. Explicit styles (§10.2) admit the
complete color domain of `../io/TERMINAL.md` §6.1 under either value and still
replace the initial style whole.

## 8. Public functions

### 8.1 Presentation guard

One Actor-local guard is shared by all public functions and every regional
presentation operation (§§10, 12, 14). A call while another
presentation of the same Actor is active, including during explicit callback
suspension, signals an ordinary `Error` before any acquisition or input. The
guard covers backend-independent preflight, acquisition, backend-dependent
validation, the presentation and owned cleanup, and is released on every exit
(normal result, Error, non-local return, acquisition failure or cleanup
failure) only after owned cleanup completed.

### 8.2 showModal, confirm and message

```protos
Terminal.showModal(dialog, appearance: "modern", extendedColors: false)
Terminal.confirm(text, title: "Confirm", appearance: "modern", extendedColors: false)
Terminal.message(text, title: "Message", appearance: "modern", extendedColors: false)
```

These own their Screen. Each first validates `appearance` (§6.4) and
`extendedColors` (§7.9) inside the guard, before constructing any convenience
widget, then performs the complete backend-independent preflight (argument
domains and §5), then acquires a Screen as §7.9 selects, presents, and in cleanup observes
`screen.close().value()`. Acquisition errors, restrictions and authority
(`../io/TERMINAL.md` §2) are unchanged and propagate unwrapped. A normal result
is answered only after close was observed successfully. A close Error is not
wrapped, suppressed, retried or replaced by a result; ordinary `ensure`
precedence applies between a presentation failure and a close failure.
Restoration after forced termination that prevents guest execution is not
promised.

- `showModal(dialog)` answers `true` after successful acceptance and `false`
  after Cancel or Escape.
- `confirm(text, title:)` presents `Dialog(title, Label(text))` and answers
  like `showModal`.
- `message(text, title:)` presents `text` under `title` with one
  acknowledgement target and answers `null` after acknowledgement or Escape.
  It introduces no widget role or Dialog parameter.

### 8.3 showOn

```protos
Terminal.showOn(screen, dialog, appearance: "modern", extendedColors: false)
```

`showOn` borrows the caller's operational Screen: it neither acquires nor
closes it, including after failure, and does not restore its previous image.
The caller keeps resource custody and must not perform competing Screen
operations during the presentation. There is no Screen recognizer: `screen`
is used only through the operations of §7.1 for its appearance and
`nextEvent`. `appearance` and `extendedColors` are validated before
structural preflight.

### 8.4 Errors

Errors and non-local returns of callbacks propagate unchanged through every
public function; none is converted to `false` or `null`. Structural and domain
violations are ordinary `Error`s.

## 9. Authority, transfer and portability

Imports confer no authority. Owned presentation uses the existing RootActor
Screen acquisition restrictions and host library authorization; no operation
transfers or delegates live Screen authority. Common widgets are ordinary
objects: Actor and isolated-parallel transfer rules apply to widget graphs and
callback captures unchanged (`../concurrency/ACTORS.md`,
`../concurrency/PARALLEL_EXECUTION.md`).

The common widget contract does not anticipate browser or GUI backends.
Mouse input and independent scrolling belong to §14; multiline grapheme
editing belongs to §§11–14. Legacy modal and regional role sets are unchanged.

## 10. Borrowed regional presentation (D293-C1-R1)

`presentationOn(screen, content, appearance: "modern", extendedColors: false)`
validates `appearance` (§6.4) and `extendedColors` (§7.9) inside the guard and
then creates a new ordinary object
with exactly these public operations:

```text
draw(row, column, height, width) -> Boolean
measure() -> frozen ordinary object
handle(event) -> Boolean
setEnabled(widget, enabled) -> receiver
setStyle(widget, foreground: "default", background: "default", reverse: false) -> receiver
```

Construction performs complete backend-independent structural preflight without
calling any Screen operation. The content is traversed with the same identity
set and depth-first structural snapshot as modal content. A Panel contributes
exactly one child; nested Dialogs, unknown roles, cycles, repeated identities
and invalid domains are rejected. No `enabled()` or `style()` query is required
of structural widgets. Independent presentations may share widgets or Screen;
their focus, carets, enablement, styles and successful draw geometry are separate.

### 10.1 Layout and drawing

Modal and regional presentation share measurement, allocation, interaction and
node drawing. Regional geometry has no outer title, Dialog, footer or status row.
A Panel has these exact extents, using the full title's Screen-measured width:

```text
minimumWidth = max(titleWidth + 4, childMinimumWidth + 2)
naturalWidth = max(titleWidth + 4, childNaturalWidth + 2)
minimumHeight = childMinimumHeight + 2
naturalHeight = childNaturalHeight + 2
```

Its child receives the interior rectangle, inset by one cell on each side.
Borders of the selected box family (§6.4) surround the full title and child;
the title keeps its position after the top-left glyph and one space. Panel
style affects only its border and title, never its child. ProgressBar minimum
width is 8, natural width 24, and height 1. For allocated width `w`, its
bracketed bar of the selected progress family has length `w - 7`, followed by
one space and a percentage right-aligned in four cells (including `%`). Fill
and empty markers are distinguishable without color.
Percentage is `floor(100 * value / maximum)` and fill is
`floor((w - 7) * value / maximum)`, all exact Integer arithmetic. For maximum
zero percentage is 100 and the bar is full. No Float or host-width limit applies.
These node rules apply in modal compositions too; existing modal geometry and
behavior are unchanged. No outer frame is added to modal dialogs.

`measure()` refreshes and verifies structure, admits every complete fixed text
and measures the content with the same domains and measurement as `draw`. It
answers a fresh frozen ordinary object with exactly the slots
`minimumWidth`, `minimumHeight`, `naturalWidth` and `naturalHeight`, each a
nonnegative exact Integer; an empty composition measures zero. It does not
query `size()`, allocate positions, write pending cells, clear, present, poll
or close the Screen, invoke callbacks, or change focus, carets, enablement or
interactive state; it neither establishes nor invalidates any previous
successful draw geometry, even when it fails. Decoration-family selections
(§6.4) are its only permitted persistent effect. A successful `measure` does
not establish event eligibility; `draw` and `handle` keep their independent
validation.

Each `draw` first invalidates its previous interactive geometry. Row and column
are nonnegative exact Integers; height and width are positive exact Integers.
The rectangle must be wholly contained in the current logical Screen geometry.
It refreshes and verifies structure, admits and measures every complete fixed
text, and computes layout before writing. If minimum extents do not fit, it
answers `false` without changing the pending image or emitting a warning.
On fit it fills only the rectangle with default-style spaces, draws through the
shared node renderer, records this successful geometry and answers `true`.
It does not call `clear`, `present`, `nextEvent` or `close`, and supplies no
transactional guarantee for operational failures during writes.

Screen's existing wide-grapheme overwrite contract remains authoritative:
a write inside a region may clear the outside part of a preexisting wide glyph
crossing the boundary. Regional presentation adds neither clipping nor cell
inspection. The caller arranges compatible regions and retains all Screen
acquisition, publication, polling and close responsibilities.

### 10.2 Events and local state

`handle(null)` answers `false`. Recognized events validate the fields they use;
resize invalidates geometry and answers `false`. A changed logical Screen size
also invalidates it. Without a compatible successful draw there is no interaction.
Before acting, `handle` refreshes and verifies structure and fit. It performs no
drawing, polling or publication. Unsupported events, Escape, mouse, and absence
of eligible targets answer `false` without implicit action.

Targets are Button, TextBox and CheckBox in depth-first order; Panel and
ProgressBar contribute none. Initial focus is the first eligible target, or
none. Tab/Down advance, Up retreats, with wrap and disabled Buttons skipped.
Enter and Space activate a Button or toggle a CheckBox. TextBox uses the same
ASCII editing, caret and viewport engine as modal presentation: Space inserts,
Left/Right move, Backspace erases. Enter neither accepts nor consumes on a
TextBox. Unsupported text leaves its value unchanged; no regional status row
is created. A recognized consumed navigation, editing or activation answers
`true`. A Button's ordinary `activate()` is invoked exactly once; its result,
including a Future, is ignored without observation, waiting or transformation.
Error, non-local return and cancellation propagate unchanged.

`setEnabled` accepts only an exact identity member whose role is button and a
canonical Boolean, validated before mutation. Buttons start enabled. Disabling
the focused Button selects the next eligible target with wrap or removes focus;
enabling when no focus exists selects the first eligible target.

`setStyle` accepts only exact members with roles label, button, textBox,
checkBox, panel or progressBar. It validates the complete palette and Boolean
before mutation, using precisely Screen's foreground, background and reverse
domains (`../io/TERMINAL.md` §6). Style belongs to this widget identity in this
presentation, never inherits, draws nothing and invokes no callback. Disabled
Buttons have a visible non-color indication included in measurement.

An explicitly stored style always replaces the initial style of §7.1
completely; attributes are never merged with initial ones and a Panel's style
is never inherited by its child. `setStyle(widget)` with every argument
defaulted stores the explicit neutral style, which then overrides the modern
initial style; the stored entry is never removed. Under `"plain"`, explicitly
styled drawables use the styled `put` exactly as before.

### 10.3 Guard, errors and custody

Construction and every operation hold the same Actor-local guard as modal
functions, releasing it by ordinary `ensure` on every exit. A reentrant or
overlapping operation, including during explicitly suspended callbacks, signals
an ordinary Error. An inactive regional presentation holds no guard. There is
no lifecycle method, background service, implicit wait, Screen ownership or
restoration operation. Callback failures are never captured or replaced.

## 11. Ordinary editing model (D294-C1-R3)

`Editor(text: "")` uses ordinary inherited
call/construct/init, with the receiver-local initialization, reflection,
delegation and freezing rules of §3. It is not a registered widget or Core
family. An uninitialized descendant must not read or modify an ancestor's
state. There are no callbacks, Screen, filesystem, clipboard, Timing, suspension
or Actor creation in this model.

The exact initial String is preserved without normalization. Initial revision
is zero, selection is `(0,0)` and history is empty. Text is limited to 1,048,576
UTF-8 payload octets inclusive, measured through existing Encoding UTF8; a real
U+FEFF counts, a synthetic internal BOM does not. Domain and limit errors leave
text, selection, revision and both history stacks unchanged.

The public editing operations are exactly:

```text
text()                    -> exact String
revision()                -> monotonic Integer
selection()               -> fresh frozen ordinary { anchor, caret }
select(anchor, caret)     -> receiver
replaceSelection(text)    -> receiver
undo()                    -> Boolean
redo()                    -> Boolean
```

Selection endpoints are exact Integers at zero-based scalar offsets that are
actual boundaries of the current text under `std:text/graphemes`, owned by
`../semantics/VALUES_AND_COLLECTIONS.md`, **Standard Library grapheme boundaries**.
Both endpoints are validated before mutation; reversed selections are retained.
CRLF is indivisible. Selection alone changes neither revision nor history.

Replacement admits only String and substitutes the exact half-open interval
`[min(anchor,caret),max(anchor,caret))`. Compute and validate resulting text,
payload, boundaries, selection and history before mutation. Collapse both
endpoints to the first real resulting boundary at or after the insertion end
(start plus inserted scalar size), including joins across an insertion or
deletion. Equal resulting text still collapses selection but changes neither
revision nor history and retains redo. Changed content increments revision
exactly once, records one undo unit with exact removed/inserted payloads and
before/after selection, and clears redo. A large insertion is still one unit;
there is no timed grouping.

Each history entry retains only original scalar offset, removed String,
inserted String and before/after selections, never a full-document snapshot.
Combined undo/redo retain at most 128 entries and 4,194,304 logical UTF-8 payload
octets of removed plus inserted Strings. Evict oldest undo entries as needed.
Moving entries between stacks does not duplicate payload. Undo/redo answer false
for an empty respective stack, otherwise true after one exact inverse/reapplied
scalar change and validated restored selection. Recorded scalar intervals need
not be current grapheme boundaries after joins. Each content-changing undo/redo
increments current revision once; it never restores an old revision number.

## 12. Borrowed editor presentation (D294-C1-R3, R4)

`editorOn(screen, editor, extendedColors: false)` validates `extendedColors`
(§7.9) inside the guard and returns a fresh ordinary object with exactly
`draw(row,column,height,width,focused:true)` and `handle(event,extend:false)`.
Construction and both operations use the same guard as §8.1 and §10; no second
reentrancy policy exists. The Screen is borrowed: presentation never acquires,
polls, clears, presents or closes it. Caller owns focus, dispatch, frame cleanup,
publication and custody. No widget registry, application loop or focus manager
is added; TextBox is unchanged.

Draw invalidates prior interaction before preflight, validates canonical Boolean
focused and the regional geometry of §10. A region below two rows or four
columns answers false with no pending contribution or enabled interaction.
A successful draw fills only its rectangle, reserves one status row, shows line
and visual column, line numbers when space permits, reverse selection and a
focused visual caret including EOF and empty lines. No wrap or native cursor API
is added. Horizontal and vertical scrolling keep the caret visible. Complete
wide cells are never split; the existing overwrite caveat across regional
boundaries remains, so the caller clears the global image before composition.

Projection uses only shared grapheme boundaries. LF, CRLF and CR separate
logical lines; a final terminator creates a final empty editable line. HT advances
to the next multiple of four visual columns. Other complete clusters are measured
by `screen.textWidth(cluster,allowUnsupported:true)`. Only canonical null projects
ASCII `?` of width one; no Error is caught for that decision. Exact model text
never changes for display. Do not send tabs, controls, separators or cluster
fragments to put, nor assume concatenating measured clusters preserves width.
Project only visible lines and lines needed for caret/navigation, with no stale
visual data from another revision.

Highlight the whole document with canonical `std:source/highlight.runs(source)`
and default limits, not separate lines or a new lexer. A cluster's first scalar
selects its canonical role (plain, comment, string, escape, number,
languageVariable, control, literal, operator, punctuation or invalid). Role/color
mapping is private presentation policy; selection and caret are decorations.
With `extendedColors: true` the editor uses extended role colors, an extended
surface for its editing area including blanks and tabs, and a continuous
status band across its rectangle; projection, viewport, clipping, selection,
caret and status text are identical to `extendedColors: false`, which keeps
the previous rendition exactly.
Only `std:source/lexer.LexerLimitError` selects explicit plain presentation;
other Errors propagate unchanged. Reuse of highlighting must match exact model,
revision and text; no incremental highlighter is introduced.

Handle validates canonical Boolean extend and recognized event structures as
§10. A text event must contain exactly one scalar admitted by Screen's text
event contract. Malformed recognized records signal ordinary Error. No edit is
allowed before compatible successful draw. Valid resize invalidates interaction
and answers false; changed Screen size likewise invalidates and answers false.
Re-evaluate current model/selection/boundaries and geometry before editing.
Null, Escape, mouse, unknown events and unhandled keys answer false.

Left/right move by one grapheme; without extend a nonempty selection collapses
toward that direction without an extra step. Home/End move to logical line
start/end, excluding the separator. Up/down/page maintain desired visual column
and choose the greatest destination boundary no further right than that column,
clamping to line end. Page distance is viewport height excluding status.
Horizontal movement and content modification reset desired column. Extend keeps
anchor while moving caret; application owns mark mode, with no modifier inference.
Backspace/Delete remove a nonempty selection or adjacent whole grapheme; a
boundary no-op is consumed. Enter inserts the first existing logical terminator,
or LF if absent. Tab inserts literal HT. Text inserts its exact scalar through
replaceSelection; recompute boundaries after content changes. Presentation keeps
no independent document/history state and no history of viewport state.

## 13. EditorView (D300-C1-R2)

```text
EditorView(editor, admitInsertion: null)
role() -> "editorView"
editor() -> exact supplied Editor identity
admitInsertion(text) -> Boolean
```

This ordinary directly Object-delegating semantic prototype uses §3's local
initialization and freezing rules. Validate the structural Editor contract
(§11), admitted text, nonnegative revision and grapheme selection endpoints
without Screen access. It retains the exact model and optional ordinary
invokable; it duplicates no document, selection, revision or history and holds
no viewport or Screen. admitInsertion admits a genuine String. Without a
callback it answers true; otherwise invoke the exact callback once with that
String locally without receiver rebinding. Require a canonical Boolean normal
result; a Future is not awaited. Error, non-local return and cancellation
propagate normally. Desktop insertion adds §14.7's pre/post checks.

## 14. Borrowed terminal desktop (D300-C1-R2)

### 14.1 Surface, guard and custody

`desktopOn(screen, menuBar:null, status:null, appearance:"modern",
mode:"tabs", tabs:"horizontal", extendedColors:false)` validates every
argument and fixed structure with zero Screen calls and returns a fresh
ordinary object exposing exactly:

```text
draw(row,column,height,width) -> Boolean
handle(event) -> Boolean
windows() -> fresh frozen Array in membership order
active() -> exact Window or null
add(window) -> receiver
remove(window) -> receiver
activate(window) -> receiver
setMode(mode) -> receiver
setTabs(orientation) -> receiver
setExtend(view, Boolean) -> receiver
reveal(view) -> receiver
maximize() -> receiver
restore() -> receiver
setOverlay(content, accept:null, cancel:null) -> receiver
clearOverlay() -> receiver
arrange(kind) -> Boolean
beginMove() -> Boolean
beginResize() -> Boolean
focus(view, part:"content") -> Boolean
```

Mode is exactly `"tabs"` or `"windows"`; orientation exactly `"horizontal"`
or `"vertical"`; arrangement exactly `"tileHorizontal"`, `"tileVertical"`,
`"tileGrid"` or `"cascade"`. Initial arrangement is cascade. Appearance uses
§6.4. After the other presentation options, `extendedColors` is validated as
an exact Boolean (§7.9), before structural observation. No registry, universal
Widget base, Application, dynamic layout tree,
event pump, Task, Actor, implicit capability or theme framework is added.

Construction and every operation, including queries, share §8.1's Actor-local
guard. Private widget/layout/editor kernels are reused directly within that
guard; no nested public presenter calls occur. Callbacks may record application
requests for processing outside handle; reentrant public calls fail. Abnormal
outcomes propagate unchanged and release the guard through ordinary ensure.
No implicit callback await, retry or rollback of application effects occurs.

The supplied Screen is borrowed. The caller acquires, clears, draws, presents,
polls, dispatches one event and observes close explicitly. Desktop never calls
openControlling, clear, present, nextEvent or close. Caller must publish the
frame before dispatch and must not overwrite its geometry before handle.
Existing authority, transfer and Screen overwrite contracts remain unchanged.

### 14.2 Identity, membership and structure

There is one membership collection, one active identity and one stacking order
of those same windows. Activation raises without changing membership order;
tabs/windows are projections of this collection, never separate managers.
Add validates the candidate *entire* desktop before mutation, appends and
activates. Unknown remove/activate signals ordinary Error. Removing active
selects next membership item, otherwise previous, otherwise null. Removing
inactive preserves active. Removal drops only that member's local state;
re-add has a fresh viewport and no retained preferred rectangle.

Validate structural protocols, never prototype identity. Share one IdentityMap
across permanent MenuBar, every menu/item, passive status, all windows and
contents, and overlay; reject cycles and every repeated widget identity. Reject
duplicate Editor model identities even in distinct EditorViews or hidden windows.
Fixed identities, roles, child order, container spacing/weights, Editor model
identity and scrollbar orientation remain stable. Invalid structural queries
signal ordinary Error with existing structural failure semantics. Candidate
membership and overlay replacement are validated before commit.

Content admits exactly the legacy regional roles plus desktop-only ScrollBar
and EditorView leaves. No nested Window, Desktop, MenuBar or Dialog. Status is
null or passive Label/Row/Column composition only. Legacy modal/regional readers
continue rejecting the new roles. Structure is checked without Screen access.
setExtend/reveal require exact registered EditorView identity; setExtend admits
only canonical Boolean. Reveal requests caret visibility on the next draw.

### 14.3 Workspace, tabs and captions

Geometry is exact Integer Screen cells within §10's borrowed rectangle.
Reserve a permanent menu row when a menu exists and a passive status row when
it fits while leaving workspace. Tab mode shows only active content. Horizontal
strip is above content; vertical strip is left with horizontal captions.
Requested orientation is remembered independently of mode/arrangement.

Horizontal natural item width is `min(24,max(6,fullCaptionWidth+4))`, reserving
four cells for active indication, spacing and potential close control even
when non-closable. If all items fit show membership order with no overflow
controls. Otherwise reserve first/last cells for previous/next, cap each item's
width to the remaining area and pack a contiguous interval of whole items,
none below six cells. Below six available item cells use compact projection.
Vertical lists are admitted only when `floor(availableWidth/3)>=10`. Until the
first confirmed manual adjustment the list width is
`min(30,floor(availableWidth/3))`. The desktop retains at most one confirmed
manual list width, shared by every member and kept across activation,
orientation and mode changes, overlays, resize, removal and addition; it is
not persisted across desktops. With a manual width the admissible interval is
from ten cells, separator included, to the available width minus the measured
minimum width of the active content, with no further maximum; the effective
width is the manual width clamped to that interval, recomputed from the current
geometry and measurement at every draw, and never replaces the retained
manual width. An empty interval uses the adaptive horizontal and compact
projections of §14.4. The last column of the list is its separator: it spans
every workspace row, including rows without items, belongs to no tab, close or
overflow target, and leaves each item's title, active marker and close
positions unchanged. One row per item. Reserve first/last rows only on overflow, retaining at least
one item row. Overflow controls change the leading index by one, clamped to
valid nonempty intervals; explicit strip scrolling may hide active without
activating another window. On activation, orientation switch or resize retain
leading when active is visible; otherwise move just enough: moving backward
makes active leading, moving forward selects the greatest fitting interval
ending at active. Membership keyboard cycling wraps independently of strip.

Admit and measure each complete new menu/tab/window caption strictly through
Screen.textWidth first. If it fits retain the original String. Otherwise use
the longest complete grapheme prefix plus ASCII `~` that fits, measuring each
candidate as a whole drawable String. Reserve markers, spacing and controls
first; never infer width from scalar count or the sum of separate widths.
Use public std:text/graphemes boundaries. Unsupported captions are not silently
substituted; operational measurement Errors propagate. Model/name identity is
unchanged. Legacy fixed widget text policy remains intact.

### 14.4 Windows, arrangements and adaptive projection

Window frames are opaque, with one-cell borders/title row, active marker,
close control only when closable, and maximize/restore control where it fits.
Body minimum derives from actual content. Membership order determines layout;
stacking determines back-to-front drawing and active is raised.

For `n>0`, tileHorizontal partitions workspace height H using boundaries
`floor(k*H/n)` with full width; tileVertical partitions width analogously.
TileGrid selects smallest positive c with `c*c>=n`, rows `ceil(n/c)`,
partitions row heights by cumulative quotient, and partitions each row's
full width by its actual `min(c,remaining)` count. Cascade offsets membership
index k by k rows and columns, using common height `H-(n-1)` and width
`W-(n-1)`. Preflight every rectangle against its true minimum.

arrange requires membership and a compatible last successful outer rectangle
under unchanged Screen geometry. Recompute current workspace/minima, even
after a consumed menu event invalidated event eligibility. If any candidate
fails answer false without changing requested mode/arrangement. Success enters
windows mode, clears maximization and commits kind. Maximization shows active
alone, follows new activation and remembers underlying arrangement; restore
clears it. Tab mode remains tab mode.
In requested tabs mode both maximize and restore return the receiver without
changing retained maximization, including any preference for later windows mode.

Manual move/resize uses preferred workspace-relative free rectangles. Clamp
effective geometry to workspace and actual minima on resize while retaining
preferred geometry for recovery. Add leaves surviving preferences unchanged;
a new free member initializes only on its next fitting window-mode draw:
`row=min(n-1,max(0,H-minHeight))`, `column=min(n-1,max(0,W-minWidth))`,
height `H-row`, width `W-column`. Commit only after successful drawing.
Removal drops only that member's state. No recascade or geometry persistence.
Candidate free initializations remain local until all required windows fit;
tabs, maximized, compact and warning projections never initialize a missing
free rectangle.

If vertical tabs fail, try horizontal, then active-only compact content. If
requested window arrangement fails, try active-only tabs. Preserve requested
preferences and membership. If active content cannot fit, draw only permitted
menu chrome and bounded ASCII warning when possible; otherwise false without
writes. No hidden content targets remain. Empty desktop draws neutral workspace
and fitting permanent chrome, with no tab strip, division or window targets.
arrange/beginMove/beginResize answer false; maximize/restore return receiver.

### 14.5 Draw transaction and event ownership

At draw entry invalidate event eligibility, validate the rectangle, revalidate
the whole graph, choose effective layout, preflight all visible measurements
and prepare hit targets before any put. Do not project hidden documents.
Draw opaque bodies back-to-front, then permanent chrome, menu and modal overlay
in stacking order, clipping complete grapheme footprints. No full-screen buffer
per document or new Screen clipping operation. Commit visible geometry only on
normal success. Failure/no-fit invalidates appropriate geometry and capture;
abnormal exit rolls back provisional move/resize and propagates exact outcome.
A compatible successful redraw preserves capture.
Compare the Screen rows/columns returned by regional validation with the prior
successful frame even when the borrowed rectangle is unchanged. A change
cancels capture, rolls back provisional geometry and requests strip following
before preparing the new arrangement. Explicit incompatible layout/activation
changes likewise cancel and roll back before applying the new request; compatible
capture survives. Changing extend policy cancels an incompatible selection
gesture without cancelling unrelated captures.

Handle uses existing common event validation and strict desktop mouse records
of TERMINAL §7.5: exactly kind/action/button/row/column/shift/alt/ctrl,
recognized action/button combinations, nonnegative exact coordinates and
canonical modifiers. No inferred modifiers, synthetic hover/click or timer.
Native f1..f12/backTab are conveniences, not essential keyboard prerequisites.
Valid resize always cancels capture/provisional geometry and invalidates old
event geometry, including before first draw; preferences/membership persist.
Other valid events require compatible successful published geometry. Refresh
structure and visible values; reject stale geometry, never calculate new
invisible targets for the current input. Consumed input invalidates eligibility
until a new draw without automatically cancelling compatible capture. Retain
compatible successful layout separately for arrange/beginMove/beginResize/focus.

Mouse order is overlay, open menu, capture/chrome, topmost opaque window,
eligible contained target. Keyboard order is overlay, menu, active gesture,
reserved shortcuts, focused target. One consumer and at most one callback per
event. Only left press activates/raises a window or positions an editor caret;
other control activations require matching identified left press/release on
the same armed visible target. A newly raised window may position a caret only
at the exact old visible target, never a newly exposed different target.

One local capture retains exact target, kind, button, original pointer and
geometry/range, thumb grab offset or selection anchor. Only matching reported
drag changes a gesture. New press, unknown release, Escape, resize, removal,
hidden target, incompatible geometry/range, failed draw or abnormal exit
cancels. Late release cannot arm anything. Selection/scroll effects already
applied remain committed. Move/resize snapshots requested arrangement and
effective rectangles, provisionally enters free on first change, keeps other
rectangles and uses original pointer deltas; keyboard arrows change one cell.
Matching release/Enter commits; cancellation restores pre-gesture requested
layout/preferences for surviving windows. beginMove/beginResize require visible
active non-maximized window and compatible geometry, otherwise false.

The vertical list separator has its own capture of the same mechanism. A left
press on it captures the button, the press column, the workspace, the holder
of the visible active content and the original effective width as the
candidate; it activates, closes, focuses and changes nothing else. Each
matching drag sets the candidate to the original width plus the column delta
from the press, clamped to the admissible interval of §14.3, ignoring rows.
Redraws during the capture use the candidate; the capture stays compatible
while a vertical list with an interactive separator, the same workspace
rectangle and the same visible active holder are drawn, and no menu, overlay
or warning is shown, and the candidate remains admissible under the current
measured content minimum. If the candidate would be clamped by changed bounds,
cancel the adjustment and restore the confirmed preference before drawing.
The separator column itself may move. A matching release
confirms; Escape, an unknown or different release, a new press (consumed
without reaching any target), resize, a silent Screen size change and every
incompatibility of §14.5 cancel without changing the retained width. Wheel
input during the capture reaches no content. Confirmation stores the candidate
only when it differs from the original effective width; otherwise the previous
retained width, including none, is kept. beginResize first starts a keyboard
adjustment of a compatible drawn separator without overlay or open menu: Left
and Right change the candidate by one cell, Home and End reach the limits, a
step at a limit is a consumed no-op, Enter confirms and Escape cancels; every
other key and all text is consumed without effect. Otherwise beginResize keeps
the window contract above. Adjustments never change documents, selections,
revisions, history, membership, stacking or window preferences.
Visible command targets must belong to the exact currently registered holder
that owned the successful plan. Removal/re-add and overlay replacement cannot
reuse the old holder's target geometry, even for the same Window or EditorView.
This requirement is separate from event eligibility and the retained outer
rectangle used by arrange.

### 14.6 Menus and generic scrollbars

Permanent bar and bounded nested lists use fixed ordinary menus; no poll loop
or Screen ownership. If the bar cannot fit, a single `Menu` entry opens the
top-level list. Show disabled indication without relying on color. Arrows,
Enter, Left-to-parent, Right/submenu, Escape-to-parent/close and ASCII sibling
mnemonics reach all commands, including bounded overflow scrolling. Escape/F10
opens the menu when no transient owns input. F6 cycles membership; other
recognized f-keys invoke at most one matching enabled MenuItem. Outside click
dismisses and consumes without click-through. Command activation invokes exact
MenuItem once and ignores its normal result; abnormal exits propagate.
Dismissal restores still-eligible prior focus.
Pointer regions retain exact Menu/MenuItem identity; path/index are navigation
data. Release requires the same semantic target, enabled where applicable, and
compatible geometry;
keyboard path transitions cannot retarget an armed click. Submenus prefer the
selected parent row but shift upward within the outer list area when necessary.
Keep at least one usable item row when it fits without both optional scroll
controls; never activate an undrawable level. Open menus consume unmatched
release/drag reports without exposing background targets.

A tab close press arms the exact Window without activating or raising it.
Matching identified left release on that visible close target invokes
Window.requestClose once without implicit removal. Window-frame close presses
retain window-mode raising behavior.

Scrollbar maximum is `max(0,extent-page)`. Reserve arrow cells only for axis
length >=3. For remaining track L>=1: with maximum zero thumb length L and
start zero; otherwise `t=max(1,min(L,floor(L*page/extent)))`, travel `d=L-t`,
start `floor(offset*d/maximum)`. For d>0 drag maps clamped thumb start s to
`floor((s*maximum+floor(d/2))/d)`, retaining grab offset. Same exact Integer
geometry serves drawing/hits; no division by zero or Float. Arrows step one,
track before/after moves max(1,page), wheel three, Home/End reach endpoints,
axis arrows/PageUp/PageDown navigate. Clamp prospective interaction offsets
before setOffset. Full-fit, zero extent or no travel has explicit inactive
indication and no fabricated drag; keyboard endpoints remain reachable when
movement exists. Generic ScrollBar changes only its semantic range; applications
inspect offset and render ordinary bounded data. No ScrollView is added.

### 14.7 Editor viewport, pointer and admission

Each desktop membership retains EditorView/model identities, top/left,
desired column, last text/revision/selection, reveal request, explicit extend,
focus part, successful projection and two ranges. Semantic EditorView holds
none of this. Reuse §12's observation, boundary checks, navigation, deletion,
exact newline/HT insertion, highlighting, EOF and status kernels; editorOn
keeps its existing unconditional draw reveal and incremental projection.

Normal EditorView minimum is three rows/five columns, reserving vertical right
track, horizontal bottom track, corner, existing status and optional gutter.
Below normal but at least two rows/four columns, hide bars while retaining
keyboard/wheel scrolling. Below compact minimum no fit. Vertical range is
logical line count including final empty line, page visible text rows, offset
first visible line. Horizontal extent is maximum exact projected width plus
one editable end cell across *currently visible* logical lines; page excludes
gutter, offset first visible visual column. Complete widths share §12's
grapheme measurement, four-column HT, null-only `?`, canonical highlighting
and binary visual-column searches. No full-document horizontal maximum or
second full line representation. Width caches require exact text/model/revision
and Screen compatibility. Changing vertical page/offset recomputes horizontal
range and clamps left. Hidden views keep state without projection.

Initial view reveals caret. Ordinary later draw does not reveal automatically;
only actual caret-affecting input, observed external selection/revision change
or reveal(view) requests it. Independent scroll changes no model selection,
text, revision or history and suppresses following until then. Resize retains
offsets subject to clamps. Never display a false caret outside the viewport.
Draw-derived clamps/reveal offsets are prospective until successful painting;
failed preflight or painting does not commit them or undo explicit scrolling.

Pointer uses last successful visible text geometry, excluding status/tracks/
corner. Gutter selects logical line start; inside HT/wide grapheme select
greatest boundary with visual start <= pointer column; beyond end select actual
line end. CRLF remains indivisible. Left press positions or extends using
actual event.shift or explicit extend, captures anchor; matching drag extends
from it clamped to visible edges, with no offscreen/timer scrolling. Wheel
moves three logical lines without model edits.

Text/Tab/Enter supply exact event.text/HT/§12 newline to admitInsertion once.
Before callback snapshot validated exact model text/revision/anchor/caret and
eligible target identity. False consumes without insertion. After true re-read
and validate those values and target eligibility; any change signals ordinary
Error before replaceSelection. Callback effects are not rolled back. No
obsolete holder or changed Screen geometry remains insertion-eligible after
the callback. No replacement rendering occurs inside admission. No
admission on drawing, deletion, movement or wheel; no implicit Future await.

focus validates exact registered view and part `"content"`, `"vertical"` or
`"horizontal"` before mutation. Hidden, inactive, overlay-excluded or incompatible
geometry answers false. Success changes only local focus, invalidates event
eligibility and cancels incompatible capture. Vertical focus arrows move a
line, horizontal arrows a column; page keys move a page, Home/End endpoints,
including consumed clamped no-ops. Escape or Tab returns to content without
insertion; subsequent content Tab inserts HT. Compact status reserves visible
ASCII V/H marker, including monochrome/minimum width. BackTab, when recognized,
traverses visible eligible generic targets and viewport parts depth-first with
wrap; generic non-editing controls also traverse with Tab. Applications offer
ordinary Escape/menu requests for viewport focus and next/previous membership;
neither mouse nor native F-keys/BackTab is required.

### 14.8 Modal overlay and no-fit exclusivity

setOverlay validates the entire candidate composition and optional exact
ordinary callbacks before replacement, cancels capture/menu and focuses overlay
content. Center it within workspace, opaque above desktop. It owns every input;
outside mouse events, unmatched releases and uncaptured drags are consumed.
Enter in content focus of a fitting EditorView prompt invokes accept
once when provided. Escape from viewport focus first returns to content (§14.7);
otherwise Escape invokes cancel once when provided, and is consumed without
a callback when absent. Ordinary buttons keep activation semantics. Never implicitly clear
overlay. clearOverlay cancels stale acceptance/capture and restores only
still-eligible prior focus.
Restore only the exact surviving prior membership, raising it through the same
activation rule if active identity changes; removal/re-add is a fresh holder.

An installed overlay remains exclusive when resized below its minimum. Preserve
exact content and callback identities, disable every background menu/window/tab/
editor target and draw an opaque bounded ASCII warning when possible. Hidden
Enter never accepts, F2 never saves background, F6 never switches membership
and mouse never activates behind it. Escape may invoke cancel only when the
exact ASCII affordance `Esc Cancel`, measured whole, fits and was actually
drawn. Otherwise no callback. If even warning cannot fit, false with no writes
or interactive eligibility; overlay persists. Recovery restores the same
overlay. Application requests bind their own exact document identity and run
outside the guard; no rollback of application callback effects is promised.

### 14.9 Desktop surfaces and color independence

The desktop appearance (§6.4) also selects its surface presentation. `"plain"`
keeps the neutral ASCII presentation of §§14.3–14.8 unchanged for either
Boolean value. `"modern"`, the default, applies one fixed private surface
policy selected by `extendedColors`. It is not a public style registry, theme,
inheritance mechanism or configurable palette. The default `false` preserves
the following basic-color styles exactly; the terminal chooses their shades.

| Surface | Foreground | Background |
|---|---|---|
| workspace | white | black |
| window and overlay content | default | default |
| menu bar | white | blue |
| menu body | white | black |
| selected menu heading or entry | black | cyan |
| tab strip and inactive tab | white | black |
| active tab | white | blue |
| inactive window frame and title band | white | black |
| active window frame | cyan | black |
| active window title band | white | blue |
| editor gutter | cyan | black |
| editor status and desktop status | white | blue |
| scrollbar track | blue | black |
| scrollbar thumb | white | black |
| overlay border | cyan | black |
| vertical tab separator | white | black |

With `extendedColors: true`, the same modern desktop selects extended
foreground/background pairs for the workspace, opaque content, raised menu
bodies and bars, selected headings and entries, tab strip and tabs, continuous
separator, active and inactive frames and title bands, editor gutters and
status, desktop status, scrollbar tracks and thumbs, and overlay borders and
content. The active logical editor line has a distinct gutter label style.
These are fixed private presentation choices using the color domain of
`../io/TERMINAL.md` §6.1; their concrete RGB values are not normative.
`colorPairs()` includes all their pairs and the automatic composed widget
pairs. No color capability is probed, no pair is allocated during drawing,
and neither a Screen acquisition nor renegotiation is implied. The Screen's
bounded rendition degradation (§7.9) applies without changing logical styles.

Every style is complete (foreground, background and reverse `false`). A
surface covers its whole region: the workspace, the menu bar row, the tab
band (every row of a vertical list), every opaque window and overlay body, the
whole title band between the frame corners (no horizontal line crosses the
title), every menu box and the whole width of its selected entry, the desktop
status row, the editor gutter on every text row and the editor status width.
The vertical list separator is drawn after the items on every workspace row
with the vertical glyph of the admitted box decoration family (§6.4), in its
own complete style that no active tab interrupts; under `"plain"`, or when the
modern family is refused, it is the ASCII `|` (neutral under `"plain"`). While
the separator is being adjusted its middle row shows an ASCII `+` and, under
`"modern"`, the separator uses reverse video; the continuous line returns when
the adjustment ends.
Ordinary widgets use the shared renderer. A neutral implicit style uses the
complete enclosing surface; an implicit style with `"default"` background
uses the surface background, while a non-default background is preserved.
Focus precedes checked styling; disabled styling takes precedence over both.
An extended desktop distinguishes muted disabled text and Panel border/title
styles. An explicitly stored regional style still replaces the initial style
whole; no style is inherited by a child. Passive status uses the complete
status surface. No new desktop style or enablement operation is added.
Composition order, geometry, hit regions, focus, glyph admission and event
semantics are those of §§14.3–14.8 in both appearances and both color modes;
no write leaves the borrowed rectangle. EditorView shares §12's canonical
semantic roles and projection: basic foregrounds are unchanged, extended
styles include text, blanks, tabs, active/inactive gutter labels and status.
Selection, caret and EOF reverse decoration remain independent of color;
wide graphemes are never split. Scrollbar track, thumb, focus and corner
presentation use the selected complete styles.

Generic ScrollBars and EditorView tracks share one presentation. Under
`"modern"` the track uses the empty glyph and the thumb the filled glyph of the
ProgressBar decoration family, selected with the same admission rule as §6.4
before any write (the ASCII family when refused; an admission Error propagates
before any put). Arrows keep their ASCII glyphs and positions; a range that
cannot move shows no thumb; a focused axis reverses its track and arrows and
shows its track as `:`. Thumb length and position come only from the exact
scrollbar geometry of §14.6.

No state depends on color alone. The active window and tab keep `*`, selected
menu entries keep `>` and headings `[...]`, disabled entries `!`, window
controls and `x` close markers stay textual, and the no-fit warning and
`Esc Cancel` affordance remain exact ASCII. The desktop's surface composition
does not change the independent `editorOn`, `presentationOn` or modal
contracts of §§7–12, including their previously selected extended styles.
