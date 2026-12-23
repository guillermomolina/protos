# Protos Semantic Widgets and Terminal Presentation v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-15

This document is the single normative owner of the ordinary Standard Library
MODULEs `std:ui`, `std:ui/editor` and `std:ui/terminal` (D290-C1-R1,
D293-C1-R1, D295-C1-R1, D300-C1-R2, D301-C1-R1 and D302-C1-R2-R1).
`std:ui` defines ordinary semantic widgets, including finite selection
widgets, separators and an authority-free file chooser. `std:ui/terminal`
presents compositions as keyboard-only modal dialogs, borrowed non-modal
regions and borrowed desktops on a terminal Screen (`../io/TERMINAL.md`).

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
ListBox  ComboBox  RadioGroup  Separator  FileChooser
```

`std:ui/terminal` exports exactly:

```text
confirm(text, title: "Confirm", appearance: "modern", extendedColors: false)  -> Boolean
message(text, title: "Message", appearance: "modern", extendedColors: false)  -> null
showModal(dialog, appearance: "modern", extendedColors: false, caret: null)  -> Boolean
showOn(screen, dialog, appearance: "modern", extendedColors: false,
       caret: null)                                                            -> Boolean
presentationOn(screen, content, appearance: "modern", extendedColors: false,
               caret: null)                                                    -> ordinary presentation object
editorOn(screen, editor, extendedColors: false, caret: null, editing: false)   -> ordinary editor presentation object
desktopOn(screen, menuBar: null, status: null, appearance: "modern",
          mode: "tabs", tabs: "horizontal", extendedColors: false,
          caret: null, doubleClickMs: null)                         -> ordinary desktop object
colorPairs(appearance: "modern")                                              -> frozen Array
```

The optional `appearance` argument (D295-C1-R1, §6.4) admits exactly the
Strings `"modern"` (the default) and `"plain"`. `editorOn` has no appearance
argument. The optional `extendedColors` argument (D301-C1-R1, §7.9) admits
exactly the Booleans `true` and `false` (the default); it is validated with the
other arguments inside the guard, before any construction, preflight or
acquisition. The optional `caret` and the D303-C1-R2 options are defined in
§17; `confirm` and `message` keep exactly their previous contracts.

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
- **Raw text.** Any exact semantic String, including controls and separators.
  Raw text is data, not a fixed application caption. Its single-visual-line
  projection (§7.4) never changes its stored value.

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
Label(text, severity: null)   text: text, possibly empty
role()        -> "label"
text()        -> String
setText(value) -> receiver
severity()    -> null, "error", "warning" or "info"
setSeverity(value) -> receiver
```

*Diagnostic severity (D304-B).* The severity domain is exactly `null`,
`"error"`, `"warning"` and `"info"`; anything else signals an ordinary Error
before mutation. A structural Label without a `severity` protocol in its
delegation chain has severity null; a present `severity()` must answer the
domain. It is re-read at every refresh. Plain draws `"Error: "`,
`"Warning: "` or `"Info: "` before the text and measures and admits the
complete drawable String whole (§6.1); modern draws the text alone with the
severity style (§7.1). Severity changes no focus, event or acceptance
behavior.

### 3.2 Button

```text
Button(label, action, enabled: true)  label: nonempty text; action: callback, not null
role()        -> "button"
label()       -> String
enabled()     -> Boolean
setEnabled(value) -> receiver
activate()    -> exact normal result of action, or null when disabled
```

The exact supplied `action` value is stored. `activate()` retrieves it
without receiver rebinding and invokes it locally with zero supplied
arguments; it is not invoked as a widget method. The normal result is
answered unchanged: it is not wrapped, interpreted, awaited or adopted, even
when it is a Future. Errors and non-local returns propagate unchanged.
A disabled Button answers `null` from `activate()` without invoking the action
(D304-C). Enablement is a canonical Boolean kept in the receiver's local state,
as MenuItem (§3.9).

### 3.3 TextBox

```text
TextBox(label, text: "", editing: false, history: null)
role()         -> "textBox" (basic) or "editableTextBox" (editing, §17.2)
label()        -> String
text()         -> String
setText(value) -> receiver
```

The label is nonempty text (§2). The value is raw text, including the empty
String. Construction and setText retain the exact admitted String. This is
a single-visual-line widget, not a multiline editor. It has no generic byte
limit, history, selection range or clipboard protocol. Terminal editing and
reversible visual projection are defined in §7.4. FileChooser imposes its
own compound Name constraint (§16), not a restriction on TextBox itself.
`editing: false` (the default) keeps exactly this basic contract and local
state; `history` must then be `null`. The rich TextBox is defined in §17.2.

### 3.4 CheckBox

```text
CheckBox(label, checked: false, enabled: true)   label: nonempty text; checked, enabled: Boolean
role()          -> "checkBox"
label()         -> String
checked()       -> Boolean
setChecked(value) -> receiver
toggle()        -> receiver
enabled()       -> Boolean
setEnabled(value) -> receiver
```

`toggle()` changes only the receiver's own state. Programmatic `toggle()` and
`setChecked()` are unaffected by enablement.

*Widget-owned enablement (D304-C).* The effective enablement of a Button or
CheckBox in a presentation is its own `enabled()` and, for a regional Button,
the presentation-local value of §10.2. A structural substitute without its own
`enabled` slot is enabled; a present `enabled()` must answer a canonical
Boolean. It is re-read at every refresh (§7.6). A disabled Button or CheckBox
is not a focus target and Space, Enter and mouse never activate or toggle it;
a focused target that becomes disabled moves focus to the next eligible target
with wrap or removes focus.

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

MenuBar accepts only structural Menu children; Menu accepts structural Menu,
MenuItem and horizontal Separator children. A nonempty Menu must have at
least one child other than a Separator; empty menus remain admitted.
Leading, trailing and consecutive separators are permitted. Children are fixed, shallow snapshots as in §3.5.
Validate the entire menu graph before mutation: reject malformed queries,
cycles, repeated semantic identities, duplicate non-null sibling mnemonics
and duplicate non-null keys anywhere in the complete composition.
Mnemonic is null or exactly one ASCII letter/digit; compare ASCII letters
case-insensitively without locale folding. Key is null, exactly `f1` through
`f12` excluding reserved `f6` and `f10`, or exactly `ctrlA` through `ctrlZ`
excluding `ctrlC`, `ctrlH`, `ctrlI`, `ctrlJ` and `ctrlM`. The latter reach a
desktop only from a Screen acquired with `controlKeys: true`
(`../io/TERMINAL.md` §7.2); admission never depends on the Screen.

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

### 3.12 ListBox, ComboBox and RadioGroup (D302-C1-R2-R1)

```text
ListBox(items, label: "", selected: null, change: null, action: null)
ComboBox(items, label: "", selected: null, change: null)
RadioGroup(items, label: "", selected: null, change: null)

role() -> "listBox" | "comboBox" | "radioGroup"
label() -> String
items() -> retained frozen Array
selectedIndex() -> null or zero-based exact Integer
setItems(items, selected: null) -> receiver
select(index) -> receiver
choose(index) -> exact normal callback result or null

ListBox alone:
activate() -> exact normal callback result or null
```

Each prototype immediately delegates to Object and follows §3's receiver-local
initialization rules. Its fixed label admits §2 text, possibly empty.
Items must be a genuine Array. Each supplied item is a nonempty semantic
String (shorthand for the same exact label and value, enabled true), or a
record immediately delegating to Object with exactly the local slots label,
value and enabled. Label is nonempty raw text; value is any exact value,
including null; enabled is a canonical Boolean.

Every accepted construction or setItems retains a fresh frozen Array of
fresh frozen canonical records in supplied order. Freezing is shallow; exact
label/value identities are retained. Duplicate labels/values are permitted.
There is no equality-based selection, conversion, sorting or normalization.
Selection is null or an in-range nonnegative exact Integer identifying an
enabled record. Empty/all-disabled snapshots admit only null. A selected item
with value null is not absence of selection. Validate the entire candidate
before mutation.

setItems establishes a new snapshot even for equal data, with supplied
selection (default null). select changes or clears selection silently.
Neither implicitly selects the first option. choose requires a non-null
enabled index; on change commit before invoking the exact optional change
callback once with a fresh frozen `{items, index, item}` carrying the exact
current snapshot and record. Same-index choose answers null without callback.
ListBox.activate invokes the exact optional action once with the same argument
shape for the current selection, without changing it; absent selection/action
answers null. Repeated activation is permitted.

Callbacks are ordinary optional invokables, without receiver rebinding or
implicit await. Exact normal results including Futures are returned. Abnormal
exits propagate unchanged, without rollback of committed selection. Presenters
ignore normal results. Construction, measure, draw, focus, scrolling, setItems
and select invoke neither callback. Callback effects on ordinary data are
allowed; subsequent refresh validates them before interaction.

Widgets retain no viewport, preview, capture, Screen or presentation focus.
Selection identity is exact snapshot plus index, not label/value equality.
Structural substitutes supply the same stable role/label, canonical immutable
snapshot and query domains. Repeated validation may reuse exact snapshot
identity. Arbitrary overriding objects remain responsible for stable,
non-suspending queries and immutable snapshots; detection of every dishonest
implementation is not promised.

### 3.13 Separator (D302-C1-R2-R1)

```text
Separator(orientation: "horizontal")
role() -> "separator"
orientation() -> "horizontal" or "vertical"
```

Orientation is fixed. Separator obeys ordinary receiver-local initialization,
has no focus, selection or action, and is admitted as ordinary content.
Only horizontal Separator may also be a direct Menu child (§14.6).

### 3.14 FileChooser (D302-C1-R2-R1)

```text
FileChooser(mode, directory, entries, action, cancel, name: "",
    location: null, editing: false)
role() -> "fileChooser"
mode() -> "open" or "saveAs"
snapshot() -> retained frozen {directory, entries} or {directory, entries, location}
parts() -> retained frozen {up, files, name, accept, cancel}
setDirectory(directory, entries, name: "", location: null) -> receiver
message() -> null or String
setMessage(value) -> receiver
submit() -> exact normal request callback result or null
request(kind, path) -> exact normal callback result
cancel() -> exact normal callback result
```

This ordinary directly Object-delegating compound prototype owns only data,
ordinary controls and explicit path-intent policy. Its exact domains,
composition and exclusive desktop-overlay admission are defined in §16.
It acquires no Filesystem or Screen authority.

## 4. Presentation protocol

The legacy modal and regional presentations accept any ordinary object whose `role()` answers a
recognized role and which implements that role's queries; prototype identity
is never consulted. Recognized roles are exactly `label`, `button`,
`textBox`, `checkBox`, `row`, `column`, `panel`, `progressBar`,
`listBox`, `comboBox`, `radioGroup`, `separator` and `dialog`. Desktop
additionally admits its desktop-only roles (§14.2) and FileChooser solely
as a whole overlay root (§16).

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
| `listBox` | `label()`, `items()`, `selectedIndex()` | `choose(index)`, `activate()` |
| `comboBox`, `radioGroup` | `label()`, `items()`, `selectedIndex()` | `choose(index)` |
| `separator` | `orientation()` | — |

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
signals an ordinary `Error` on any structural difference; it never silently
rebuilds, clones or reparents widgets. Fixed selection labels and separator
orientations are stable; selection snapshots/indices are data rather than
structural children. FileChooser's fixed five children participate in the
same whole-graph identity validation (§16).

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
indicator. Focus reservations are stable between states. Plain retains
textual indications independently of color and reverse; modern follows
§6.4. Selection roles and Separator use §15's additional measurement rules.

*Presentation policy:* except for the exact strings of §6.4, the
decorations, focus and caret glyphs and the natural viewport width are not
standardized.

Application text (titles, labels, captions, TextBox and CheckBox labels and
status messages) is always admitted whole with the strict one-argument
`screen.textWidth(text)`. It is never substituted, and an admitted visible
prefix never stands in for the complete fixed text. Generated decoration glyphs of §6.4 and complete raw-data graphemes of
§7.4 may use `screen.textWidth(glyph, allowUnsupported: true)`. Fixed
application captions remain strictly admitted.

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

Appearance is validated inside the Actor-local guard (§8.1) before widget
construction, structural preflight, Screen query or acquisition. It admits
exactly the Strings "modern" (default) and "plain". Each presenter owns
private appearance state; there is no public theme, registry or automatic
profile switch.

D302-C1-R2-R1 revises focus, selection, enablement and active-window visual
states. Plain preserves textual distinctions independently of color and reverse.
Modern uses complete styles instead of redundant synthetic punctuation. If
physical colors and reverse collapse, modern need not distinguish all these
states. Semantic state, keyboard access and custody are unchanged; the
explicit modern FileChooser spacing of §16.3 is a presentation-only geometry
refinement.

Decoration families are selected independently:

| Family | Modern glyphs, in probe order | Plain glyphs |
|---|---|---|
| Box | `┌ ┐ └ ┘ ─ │` | `+ + + + - \|` |
| Progress | `█ ░` | `= -` |
| ComboBox arrow | `▼` | `v` |
| RadioGroup marks | `○ ●` | `( )`, `(*)` |
| Window controls | `× □ ▣` | `x ^ v` |
| Chooser parent arrow | `↑` | `^` |
| EditorView resize grip | `◢` | `+` |

Plain uses ASCII families without modern-decoration probes. Modern lazily
selects a needed family using `screen.textWidth(glyph, allowUnsupported: true)`:
exact Integer 1 admits a glyph; all must pass. Null or any other valid
nonnegative Integer selects the complete ASCII family immediately. Malformed
normal results signal Error; operational failures and abnormal exits propagate
unchanged. Retain the family only after normally completed selection. Failed
or interrupted probes leave no partial selection; later need retries from the
first glyph. Strict measurement of complete drawable strings still applies.
Radio marks reserve the same three cells in both families.

The exact plain Button faces are:

| State | Face |
|---|---|
| unfocused | `" [ caption ] "` |
| focused | `">[ caption ]<"` |
| disabled | `"![ caption ]!"` |

A plain disabled CheckBox draws `"![x] label!"` or `"![ ] label!"`; plain
CheckBox measurement reserves that face. Modern keeps the CheckBox face and
paints it whole with the disabled style, which precedes checked and focus
styles.

Modern Button face is the exact caption padded by three spaces per side,
except the generated FileChooser Up face (§16.3). The normal and focused
faces have their own complete surface, distinct from their containing surface.
Use complete normal, focused, armed-pressed and disabled styles. Precedence:
disabled, actual matching armed capture, focused, normal. Keyboard activation
does not invent an armed state. Reserve maximum measured width of eligible
plain variants and, under modern, its complete face; changing focus/enablement
cannot move hits. Modal footer follows the same face policy and existing
validation/cancellation contracts. Modern TextBox and CheckBox leave reserved
redundant focus markers blank; actual caret/check indication remains. Modern
TextBox omits the generated square brackets and paints its whole value
viewport, including reserved trailing padding, with a complete field style.
The label stays on the containing surface. Modern ComboBox uses the same
normal/focused value-surface policy, including its arrow, independently of
its label. Plain retains its textual focus markers and TextBox brackets.
Explicit regional styles still replace the complete automatic widget style. Meaningful checks, document dirty markers,
error content, caret and selection, submenu/scrolling affordances, splitter
adjustment and hidden-axis V/H status are preserved. Panel and ProgressBar
extents are unchanged. Decorations stay within their rectangles.

Both extendedColors values have identical geometry and interaction for a given
appearance. Explicit regional styles replace complete automatic styles and may
obscure automatic visual distinctions.

## 7. Terminal presentation

### 7.1 Rendering

Plain modal rendering uses `size()`, strict `textWidth(text)`, `clear()`,
`put(row, column, text)` and `present()`. Raw-data projection in either
appearance may require the existing `textWidth(glyph, allowUnsupported: true)`
(§7.4). Modern additionally uses that operation for §6.4 decoration probes
and existing styled `put(row, column, text, foreground:, background:, reverse:)`
(`../io/TERMINAL.md`). The presenter
recomposes the complete pending image from validated current state, then calls
`present()`. Fixed controls never draw outside their allocated rectangles;
`Screen.put` alone clips at the physical right edge. Plain retains its non-color state indications; modern follows §6.4.
Actual caret and check indications remain. A non-null
status message is admitted whole with `textWidth` before the pending image is
cleared or modified, never by its visible prefix only; an inadmissible message
propagates the Screen's Error and is never substituted. Semantic behavior is independent of color and reverse video; modern visual
state distinctions may depend on them (§6.4).

Initial styles. `"plain"` draws every cell with the neutral style. `"modern"`
with `extendedColors: false` (the default) uses these initial basic styles,
where every attribute not listed is `"default"` or `false`; `"modern"` with
`extendedColors: true` uses the extended initial styles of §7.9 instead:

| Drawable | Initial style |
|---|---|
| ordinary content (Label, TextBox/ComboBox label, unchecked CheckBox) | neutral |
| unfocused TextBox viewport or ComboBox value face | foreground `"black"`, background `"white"` |
| focused TextBox viewport or ComboBox value face | foreground `"white"`, background `"blue"` |
| unfocused Button and footer target | foreground `"white"`, background `"blue"` |
| Panel border and title | foreground `"cyan"` |
| ProgressBar | foreground `"cyan"` |
| modal title | foreground `"cyan"` |
| checked CheckBox | foreground `"green"` |
| focused Button or CheckBox | reverse `true` |
| focused modal footer target | reverse `true` |
| disabled Button | foreground `"blue"`, background `"black"` |
| actually armed Button | foreground `"black"`, background `"cyan"` |
| error / warning / info Label | foreground `"red"` / `"yellow"` / `"cyan"` |

Focus takes precedence over checked styling; Button precedence follows §6.4.
Selection widgets use §15's complete state styles. Under the basic styles, status messages, the insufficient-size warning
and unused cells are neutral; under either style set the insufficient-size
warning and unused cells are neutral. Regional style precedence is defined in §10.2.

### 7.2 Focus

Focus targets are, in order, the body's `button`, `textBox`, `checkBox`,
`listBox`, `comboBox` and `radioGroup` widgets in depth-first child order, followed by the built-in Accept and Cancel
targets. The acknowledgement-only `message` presentation has the body targets
followed by one acknowledgement target. Labels and containers are never focus
targets. Initial focus is the first target, and navigation wraps in both
directions. Focus, caret and viewport state are presentation-local.

### 7.3 Events and keys

The presenter consumes existing Screen events (`../io/TERMINAL.md` §7).
Null denotes no recognized event. Owned acquisition uses the existing editing
key domain (§7.9); borrowed presenters admit BackTab when supplied. No native
function-key or mouse prerequisite is added.

An open ComboBox popup owns input (§15.3). Otherwise a focused selection widget
consumes its own navigation and activation keys (§15). For ordinary targets:

| Input | Effect |
|---|---|
| `tab`, `down` | next focus target |
| `up`, `backTab` | previous focus target |
| `left`, `right` | move TextBox caret by complete grapheme |
| `home`, `end` | move TextBox caret to endpoint |
| `backspace`, `delete` | remove adjacent complete grapheme |
| `escape` | Cancel (dialog) or dismiss (message) |
| text `" "` | insert into TextBox; toggle CheckBox; activate Button or footer |
| `enter` | activate Button or footer; toggle CheckBox; attempt acceptance from TextBox |
| other admitted text | insert exact scalar into focused TextBox |

Navigation wraps. Custom Button activation invokes the exact operation once,
ignores its normal result including a Future, and never implicitly accepts
or closes the dialog. Mouse records have no action in keyboard-only modal or
regional presentation. Resize and incompatible geometry retire popup preview;
an event addressed to an invalidated popup cannot reach another target.

### 7.4 Terminal editing

TextBox stores exact raw text (§2) on one visual line. Programmatic controls,
separators and unsupported graphemes remain data. No trimming, escape parsing,
normalization, substitution or generic size limit is introduced.

Caret and viewport are local to the presenter and use canonical grapheme
boundaries. Initially the caret is at the end. External replacement clamps its
old scalar offset to the greatest real boundary not greater than that offset.
Left/Right move whole graphemes; Home/End reach endpoints; Backspace/Delete
remove adjacent whole graphemes with endpoint no-ops. An admitted ordinary
Screen text event inserts its exact scalar through setText and places the caret
at the first resulting boundary at or after insertion. Tab and Enter keep their
presentation command behavior; no newline/Tab insertion, multiline editor,
new history, undo, selection model or clipboard binding is added.

Raw-data projection is shared by TextBox, option captions and FileChooser:

- Preserve exact underlying String and its canonical grapheme boundaries.
- Escape a raw backslash as two ASCII backslashes.
- Escape C0/C1 controls, U+2028/U+2029 and bidi controls U+061C, U+200E/U+200F,
  U+202A–U+202E and U+2066–U+2069. An escaped complete cluster is represented
  by its scalars as literal ASCII `\u{hex}`, lowercase hexadecimal without
  leading zero except zero itself.
- Otherwise use the complete grapheme only when admitted as a drawable one-
  or two-cell glyph. Null or another valid nonnegative Integer width denotes
  display refusal and selects reversible scalar escaping. Malformed widths
  and operational Errors propagate, never classified as unsupported.
- Generated ASCII escape tokens require strict admission and exact width.
  Never send controls or split an admitted wide glyph.

Field viewport clipping may cut escaped ASCII tokens at ASCII boundaries,
retaining mapping to the same original raw grapheme. Caret/edit offsets stay
raw grapheme boundaries. Option captions clip by complete projected tokens
plus ASCII tilde when necessary; if no token fits, show tilde when it fits.
Identical display prefixes/spellings do not identify underlying items or data.
Preflight visible content and caret mapping before drawing; never expand all
list labels per frame. FileChooser's prospective Name bound (§16.2) consumes
over-limit edits without mutation and produces a diagnostic. Standalone
TextBox remains unbounded.

### 7.5 Validation and acceptance

Each acceptance attempt invokes `validate()` exactly once. A `null` result
permits acceptance; the presentation then re-reads all state, verifies the
structure and raw-text domain (§7.6), recomputes the geometry with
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
may style the modal status message. Extended styles follow §6.4's modern color-first policy. Plain preserves
its textual indications. Meaningful check, error and caret indications and
independent Editor selection/reverse decoration are unchanged. Layout, measurement, clipping, hit regions, events and results
are identical for both values. *Presentation policy:* the concrete extended
colors are private and not normative.

`colorPairs(appearance: "modern")` validates `appearance` inside the guard and
answers a fresh frozen Array of frozen two-element Arrays: the complete set of
`(foreground, background)` declarations used by the extended initial styles of
that appearance, including desktop surfaces, composed automatic widget styles,
menu mnemonic and selected-disabled styles, shadows, chrome, selection widgets
and chooser states (§§14–16). Retain the existing declaration order and extend
the complete plan, deduplicating by first occurrence,
within the `colorPairs` limit of
`../io/TERMINAL.md` §2.2, and empty for `"plain"`. It calls no Screen
operation, acquires nothing and requires no native authority. Applications
compose it with their own declarations by ordinary Array construction and
pass the result to `Screen.openControlling(colorPairs:)`.

Owned presenters (§8.2) acquire their Screen with
`Screen.openControlling(keys: "editing", colorPairs: colorPairs(appearance))`
exactly when `appearance` is `"modern"` and `extendedColors` is `true`, and
with `Screen.openControlling(keys: "editing")` otherwise. Borrowed presenters never acquire or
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
Mouse input belongs to §14; finite selection and scrolling use §15. Multiline
grapheme editing belongs to §§11–14, single-line raw-text editing to §7.4.
FileChooser conveys Path intent without acquiring authority (§16).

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
drawing, polling or publication. Popup ownership follows §15.3, including
consumed cancellation and retirement on incompatible geometry. Without an
owning popup, unsupported events, Escape, mouse and absence of eligible
targets answer `false` without implicit action.

Targets are Button, TextBox, CheckBox, ListBox, ComboBox and RadioGroup in
depth-first order; Panel, ProgressBar and Separator contribute none. Initial
focus is first eligible or none. Tab/BackTab traverse with wrap and disabled
Buttons skipped. Focused selection roles consume their own keys (§15);
otherwise Down advances and Up retreats. Enter/Space activate a Button or
toggle a CheckBox. TextBox shares §7.4's Unicode editing, caret and viewport;
Enter neither accepts nor consumes on a regional TextBox. No regional status
row is created. A recognized consumed navigation, editing or activation answers
`true`. A Button's ordinary `activate()` is invoked exactly once; its result,
including a Future, is ignored without observation, waiting or transformation.
Error, non-local return and cancellation propagate unchanged.

`setEnabled` accepts only an exact identity member whose role is button and a
canonical Boolean, validated before mutation. Buttons start enabled. The
effective enablement also requires the Button's own `enabled()` (§3.4). Disabling
the focused Button selects the next eligible target with wrap or removes focus;
enabling when no focus exists selects the first eligible target.

`setStyle` accepts only exact members with roles label, button, textBox,
checkBox, panel, progressBar, listBox, comboBox, radioGroup or separator.
A ComboBox's complete explicit style also applies to its own popup. It validates the complete palette and Boolean
before mutation, using precisely Screen's foreground, background and reverse
domains (`../io/TERMINAL.md` §6). Style belongs to this widget identity in this
presentation, never inherits, draws nothing and invokes no callback. Plain disabled Buttons retain a visible non-color indication included in
measurement; modern uses the complete disabled style.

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
replaceRange(start, end, text) -> receiver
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

`replaceRange(start, end, text)` (D303-C1-R2) admits a genuine forward
half-open scalar range: `start` and `end` exact Integers, `start <= end`, both
actual grapheme boundaries of the current revision; then a genuine String.
It substitutes exactly that range through the same transaction as
`replaceSelection`, without selecting it first: the same collapse, equal-content,
revision, history, budget, limit and atomicity rules apply, and the history
entry records the genuine previous selection as its before selection. An
inadmissible range or text leaves text, selection, revision and both stacks
unchanged; a frozen receiver fails its ordinary mutation.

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
EditorView(editor, admitInsertion: null, editing: false, admitEdit: null)
role() -> "editorView" | "editableEditorView"
editor() -> exact supplied Editor identity
admitInsertion(text) -> Boolean
admitEdit(start, end, text) -> Boolean      (editing views only)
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

`editing` (D303-C1-R2) admits exactly a Boolean. With `false` the view keeps
role `"editorView"`, exactly the previous local state and structural contract,
never consults `replaceRange` and requires `admitEdit` to be `null`. With
`true` the role is `"editableEditorView"`, the model must additionally expose
an invokable `replaceRange`, `admitInsertion` must be `null` and `admitEdit` is
`null` or an ordinary invokable. `admitEdit(start, end, text)` answers true
without a callback; otherwise it invokes the exact callback once, without
receiver rebinding, with a fresh frozen ordinary Object holding exactly
`start`, `end` and `text`, and requires an exact Boolean normal result; no
truthy conversion is performed and a Future is not awaited. Error, non-local
return and cancellation propagate normally.

## 14. Borrowed terminal desktop (D300-C1-R2)

### 14.1 Surface, guard and custody

`desktopOn(screen, menuBar:null, status:null, appearance:"modern",
mode:"tabs", tabs:"horizontal", extendedColors:false, caret:null,
doubleClickMs:null)` validates every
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
setOverlay(content, accept:null, cancel:null, title:null,
    defaultButton:null, cancelButton:null) -> receiver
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

Content admits ordinary regional roles (§4) plus desktop-only ScrollBar and
EditorView leaves. FileChooser is allowed solely as the whole overlay root.
No nested Window, Desktop, MenuBar, Dialog or FileChooser. Status is null or
passive Label/Row/Column only. Modal/regional readers reject desktop-only roles.
Structure is checked without Screen access.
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

Window frames are opaque, with one-cell borders/title row, a reserved active
indication cell, close control only when closable, and maximize/restore where
it fits. Plain retains the active asterisk; modern leaves that cell blank
and uses active style. Tabs follow the same policy.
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

#### Window controls and shadows (D302-C1-R2-R1)

Maximize/restore requires frame width at least 12; close requires closable and
width at least 8. Each occupies its existing three-cell upper-right region,
maximize/restore before close. Title captions fit after reserving controls.
Modern uses §6.4's family padded one space on each side; plain retains brackets.
Modern tab close uses the admitted close glyph in its existing one-cell region.
Actual matching armed chrome controls have a distinct pressed style. Existing
raising/non-raising rules remain. No invisible target, minimize, hover,
double-click or implicit Window destruction is introduced.

Modern floating cascade/free windows (not tiled or maximized), menu boxes and
overlays may have a blank-cell opaque shadow extending one cell below and two
cells right, clipped to permitted workspace/rectangle. Draw it behind its
owner in stacking order; no extra layout extent or actionable target. Shadow
cells occlude lower targets and consume pointer input without activation.
Higher opaque surfaces win. Plain has no shadow. Existing whole-wide-grapheme
overwrite semantics remain; no Screen readback, alpha blend, per-window buffer
or clipping API is added.

### 14.5 Draw transaction and event ownership

At draw entry invalidate event eligibility, validate the rectangle, revalidate
the whole graph, choose effective layout, preflight all visible measurements
and prepare hit targets before any put. Do not project hidden documents.
Draw opaque bodies and admitted shadows back-to-front, then permanent chrome,
menu, modal overlay and any eligible local ComboBox popup in stacking order,
clipping complete grapheme footprints. No full-screen buffer
per document or new Screen clipping operation. Commit visible geometry only on
normal success. Failure/no-fit invalidates appropriate geometry and capture;
abnormal exit rolls back provisional move/resize and propagates exact outcome.
A compatible successful redraw preserves capture. Compatibility includes
exact visible owner/target, required snapshot/index/item identity, geometry
and range. Fully occluded, externally retargeted or incompatible captures
retire. A thumb's own committed drag may update its expected offset; unrelated
external offset changes cancel capture.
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

A local ComboBox popup owns input before underlying content and desktop menu
commands, within the exclusive custody of its owning overlay if applicable.
Otherwise mouse order is overlay, open menu, capture/chrome, topmost opaque
window, eligible contained target. Keyboard order is overlay, menu, active
gesture, reserved shortcuts, focused target. Shadow cells are opaque
non-actionable hits. An invalidated popup cannot expose another consumer to
its pending event. One consumer and at most one callback per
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
top-level list. Plain retains explicit selected/disabled indications; modern
uses the complete menu styles below. Arrows,
Enter, Left-to-parent, Right/submenu, Escape-to-parent/close and ASCII sibling
mnemonics reach all commands, including bounded overflow scrolling. Escape/F10
opens the menu when no transient owns input. F6 cycles membership; other
recognized f-keys and Ctrl+letter keys invoke at most one matching enabled
MenuItem, before the focused target and only while no overlay, open menu, popup
or gesture owns input. A list entry shows its key as `F2` or `Ctrl+Z`. Outside click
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

Modern headings retain one space each side and a complete selected surface
instead of brackets. Menu rows reserve left/right padding cells; selected
style fills the row including hints and padding. Normal, selected, disabled
and selected-disabled styles are independent. Disabled precedence retains
selected background but suppresses mnemonic accent. Plain keeps state marks.

Admit whole fixed headings and labels before fitting, including collapsed
menus. Modern accent may highlight the first complete grapheme consisting of
one ASCII letter/digit matching the declared mnemonic under ASCII fold. Never
accent a combining fragment or infer another binding. If absent, clipped or
not safely separable into style runs, use a measured optional trailing mnemonic
hint when it fits; plain uses the hint for every declared mnemonic when it fits.
Reserve actual key/submenu hint first; optional hint requires a caption cell
and padding. Preflight exact style fragments and complete-prefix offsets. If
width cannot be preserved, omit accent; keyboard binding remains unchanged.

Horizontal menu Separator occupies one row in scroll extent and has no
mnemonic, key, selection or callback. Keyboard skips it; pointer input there
is consumed without click-through. Disabled ordinary MenuItems remain
navigable but cannot activate.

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

Normal EditorView minimum is three rows/five columns. For allocated H by W,
reserve one bottom row shared by status and horizontal track, and one right
column for vertical track over H-1 text rows and its bottom corner. Normal
text area is H-1 rows by W-1 columns. Compact geometry below normal but at
least two rows/four columns uses H-1 rows by W columns, one bottom status row
and no physical tracks/corner. Below compact minimum there is no fit. Vertical range is
logical line count including final empty line, page visible text rows, offset
first visible line. Horizontal extent is maximum exact projected width plus
one editable end cell across *currently visible* logical lines; page excludes
gutter, offset first visible visual column. Complete widths share §12's
grapheme measurement, four-column HT, null-only `?`, canonical highlighting
and binary visual-column searches. No full-document horizontal maximum or
second full line representation. Width caches require exact text/model/revision
and Screen compatibility. Changing vertical page/offset recomputes horizontal
range and clamps left. Hidden views keep state without projection.

Let B = W-1 normal and B = W compact. Reserve a two-cell status prefix: two
spaces for content, `V ` or `H ` for axis focus. One-based exact decimal line
and visual column use `Ln n Col m` or compact `L<n>:C<m>`.

Measure complete strings. In normal geometry try full, then compact status;
choose the first whose width S leaves one separator and at least four track
cells. Track origin is column+S+1 and length B-S-1. Otherwise hide horizontal
track and use full, compact or prefix plus `~`, in that order. Compact uses
that latter status policy without tracks. Never show partially clipped digits.
Plain retains axis prefix. Modern may leave it blank when both tracks are
visible and the actual track indicates focus; retain V/H for hidden axes and
compact geometry. No hidden physical hit; horizontal page/extent are independent
of physical track length. Use actual origin and length for hits and thumb drag.
Status and neutral corner are not scrollbar targets. Relevant rectangle/range
changes retire incompatible capture.

When Desktop already owns an eligible floating, non-maximized resize target
at the editor corner, that cell may show the admitted `◢`/`+` grip, reusing
existing resize ownership without a second grip, extra allocation or independent
mechanism. The standalone editorOn (§12) is unaffected.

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

setOverlay validates the entire candidate composition, optional exact ordinary
callbacks and title before replacement, cancels capture/menu and focuses
overlay content. Title is null or nonempty §2 text, admitted whole strictly at
draw preflight. Center it within workspace, opaque above desktop. It owns every input;
outside mouse events, unmatched releases and uncaptured drags are consumed.
Enter in content focus of a fitting EditorView prompt or visible focused
TextBox invokes accept once when provided and the exact drawn target remains
eligible. Hidden or incompatible fields cannot accept. Escape from viewport focus first returns to content (§14.7);
otherwise Escape invokes cancel once when provided, and is consumed without
a callback when absent. Ordinary buttons keep activation semantics. Never implicitly clear
overlay. clearOverlay cancels stale acceptance/capture and restores only
still-eligible prior focus.
Restore only the exact surviving prior membership, raising it through the same
activation rule if active identity changes; removal/re-add is a fresh holder.

Untitled ordinary overlays retain geometry. Titled overlays use the existing
upper frame row as title band, with close at upper right only when cancel is
present and width is at least eight. Matching identified left press/release
in the existing three-cell region invokes exact cancel once; title fits after
reserving close. Normal modern titled overlays omit redundant bottom `Esc Cancel`
text while retaining Escape cancellation. Plain, untitled and no-fit cancellation
retain their existing affordance policy. No-fit exposes no title-close hit.
Modern titled overlays, FileChooser included, inset their content by one blank
row below the title band and one blank column before the right border. The
natural outer size includes both. Each is omitted independently when the
workspace cannot hold it together with the content minimum, so the inset never
raises the minimum outer size. Plain and untitled overlays have no inset.
No callback result implicitly clears the overlay or affects another window.

Designated Buttons (D304-A). `defaultButton` and `cancelButton` are null
or exact Button focus targets of the candidate content, never the same
Button; `defaultButton` with non-null `accept`, or `cancelButton` with
non-null `cancel`, signals an ordinary Error before replacement, and a
FileChooser overlay rejects both. A designation replaces the corresponding
callback: every rule above that invokes accept or cancel (Enter from a
fitting prompt or TextBox, Escape, title close, no-fit Escape) instead
activates the designated Button exactly as its own activation, only while it
is enabled and, in a fitting overlay, drawn in the committed frame; otherwise
the input is consumed without a callback. A focused Button, CheckBox and
selection widget keep their own Enter; popups keep priority. With
`cancelButton`, no bottom `Esc Cancel` text is drawn while the overlay fits;
no-fit keeps its exact ASCII affordance rule.

FileChooser overlay requires explicit accept and cancel arguments null. Its
own submit/cancel supply those operations (§16). Default title is `Open file`
or `Save As` by mode; supplied title overrides. An ordinary overlay's ComboBox
popup retains transient input priority; Escape first cancels the popup.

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
keeps the neutral ASCII indications of §§14.3–14.8 for either Boolean value,
with the shared additive geometry of D302. `"modern"`, the default, applies one fixed private surface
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
| overlay border | cyan | default |
| vertical tab separator | white | black |

With `extendedColors: true`, the same modern desktop selects extended
foreground/background pairs for the workspace, opaque content, menu
bodies and bars, selected headings and entries, tab strip and tabs, continuous
separator, active and inactive frames and title bands, editor gutters and
status, desktop status, scrollbar tracks and thumbs, and overlay borders and
content. In both modern color modes, the overlay border shares the content
background; its line has a distinct foreground. A titled overlay retains its
separate title band and the bounded shadow remains outside the overlay.
The active logical editor line has a distinct gutter label style.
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
Focus precedes checked styling. Buttons follow §6.4; disabled menu items
retain selected background while suppressing mnemonic accent.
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

Plain retains active asterisks, selected/disabled menu markers and textual
chrome controls independently of color and reverse. Modern uses approved
complete surfaces and styles (§6.4) with redundant marker cells blank where
specified. No-fit warning and its `Esc Cancel` affordance remain exact ASCII.

Modern extended policy includes normal, selected, disabled, selected-disabled
and mnemonic roles, opaque shadow, pressed controls, selection focus and
chooser states. Nominal sRGB targets are 4.5:1 for ordinary logical text and
3:1 for meaningful non-text boundaries. These are engineering targets, not WCAG
conformance claims or physical guarantees. Exact RGB values remain private.
All automatic pairs belong to §7.9's bounded acquisition plan; no draw-time
allocation/redefinition, color capability probe or automatic plain switch.
The independent editorOn contract is unchanged. Modal and regional presenters
share the explicitly revised D302 ordinary-widget appearance, editing and
selection contracts.

## 15. Shared finite-selection presentation (D302-C1-R2-R1)

### 15.1 Common ownership and projection

ListBox, ComboBox, RadioGroup and Separator are ordinary content in modal,
regional and desktop composition, including Row/Column/Panel. Reuse shared
structural admission, layout, renderer, guard and exact Integer scroll kernel.
No nested public presenter, independent loop, generic selection model or new
Screen operation. Focus, viewport, preview, scroll and capture are local to the
presenter/holder. Validate a new immutable snapshot before use; it resets
viewport and retires preview/capture. External selection change requests reveal
on next successful draw. Unchanged selection does not auto-follow after
explicit scrolling. Removal/re-add establishes fresh holder-local state.

Before dispatch validate exact current snapshot, index, item, selection and
visible target/range as relevant. Only visible item captions are projected
using §7.4. Fixed labels are admitted strictly whole. New snapshot validation
is linear in records, excluding independent content cost. No widget per item,
full rendered list image or arbitrary generic option count limit. A consumed
event invokes at most one application callback, excluding nested calls by that
callback. Ignore normal results without await; abnormal outcomes propagate and
retire incompatible local state. Committed choice remains ordinary data.

### 15.2 ListBox

One bordered region, with nonempty fixed label in top border. Minimum five
columns by three rows, enlarged to at least measured label width plus four;
natural at least 26 by eight and never below minimum. One item per interior
row, rightmost interior cell reserved for vertical scrollbar, even inactive.
Range extent item count, page visible item rows, offset first visible row;
use §14.6 geometry. Clip projected captions per visible row; generated empty
notice if it fits is not selectable. Modern fills selected row, mutes disabled
items and distinguishes focus border. Plain preserves explicit focus, selected
and disabled indications. Empty/all-disabled remain focusable for inspection.

Down/Up choose enabled next/previous without wrap; from null Down first and
Up last. Home/End choose endpoints. PageDown/PageUp seek enabled near index
plus/minus visible page, prefer requested direction then nearest enabled toward
current. Endpoints consume as no-ops. Enter activates only enabled selection
visible in the last successful compatible draw. Desktop matching left press/
release on same visible enabled item chooses only; never activates. Wheel and
track alter offset without selection/action. Thumb capture uses shared scroll
geometry. No double-click, arbitrary item widgets, multicolumn rows or range
selection.

### 15.3 ComboBox

Noneditable one-row face with fixed label prefix when nonempty, selected
caption or blank for null, dedicated rightmost down-arrow cell. Minimum five
cells plus measured prefix; natural at least 26. Plain uses `v`, modern uses
§6.4 family. In modern appearance, the label remains on the containing
surface and the value region (including blank selection, padding and arrow)
uses the complete field style, focused or normal (§6.4). Closed Up/Down choose neighbors without wrap, Home/End endpoints;
Enter/Space or matching desktop left release opens.

One local popup per presenter, tied to exact owner/holder/snapshot/committed
selection/geometry. No extra ListBox semantic state, overlay operation, Screen
or loop. Preview starts at selected or first enabled (null if none); reveal
it without selection change/callback. Prefer anchor side with most available
rows in permitted presenter/holder rectangle, below on tie. Require at least
one data row plus two borders, otherwise stay closed. Width at least five,
face width when permitted, clipped/shifted within region. Max eight data rows,
fewer when necessary. Use shared ListBox row/scroll kernel.

Popup owns all input above underlying content/menu/shortcuts, within owning
overlay custody if applicable. Up/Down/Home/End/Page move provisional enabled
candidate; wheel/track inspect without committing. Enter or matching left
release on visible enabled candidate closes then chooses once. Escape or
outside click cancels without change/callback, consumes without click-through.
Tab cancels and advances once; BackTab reverses where supplied. Resize, silent
Screen dimension change, owner/geometry incompatibility, snapshot change,
external selection change, hidden owner, failed draw or callback abnormal exit
retire preview/capture. No invalidated event commits hidden data or activates
underlying targets.

### 15.4 RadioGroup

One focus target, fixed header when label nonempty, all options displayed one
per row. Minimum/natural height max(1,itemCount) plus optional heading; width
at least five and fixed heading width. Clip option captions by full projected
tokens. No scroll model, hidden rows, independent RadioButton Booleans or
registry. Empty/all-disabled remain valid and focusable. If all rows cannot
fit, content does not fit. Mutually exclusive marks use equal-width admitted
modern circles or ASCII `( )`/`(*)`; plain explicit focus. Checked state is
independent of focus, disabled item style does not erase group focus.

Up/Left and Down/Right choose enabled previous/next with wrap; from null last/
first respectively. Home/End endpoints. Enter/Space chooses first enabled if
absent, otherwise retains selection. Desktop matching release chooses enabled
visible option. User cannot toggle selected option off; select(null) is
explicit programmatic clearing.

### 15.5 Separator

Minimum/natural one by one. Draw admitted box-family line along allocated
orientation, centered on perpendicular axis; fill remaining area with enclosing
surface. No new glyph family, focus or interaction. Menu use follows §14.6.

## 16. Authority-free compound FileChooser (D302-C1-R2-R1)

### 16.1 Directory observation and composition

Mode exactly `"open"` or `"saveAs"`; action/cancel exact non-null ordinary
invokables. Directory is a genuine portable Path, including empty relative
root, admitted using std:io/paths operations. Formatted relative text at most
1,048,576 UTF-8 bytes. Entries null denotes unavailable observation, distinct
from empty, or a genuine Array of direct-child ordinary records containing
exactly name and kind. Name nonempty semantic String other than `.` or `..`;
kind exactly `"directory"`, `"regular"`, `"link"` or `"other"`. Reject duplicate
exact names; preserve nonportable names as data and classify eligibility
separately. At most 4096 records and 1,048,576 aggregate raw UTF-8 name bytes,
inclusive. Reject whole invalid/oversized candidate without successful
truncation or partial snapshot. This is retained observation budget, not a
provider enumeration limit.

Fresh frozen snapshot contains exact admitted directory and fresh frozen Array
of fresh frozen name/kind records, or null entries. Order directory, regular,
link, other; within kind exact Unicode scalar lexicographic name order. No
normalization, locale folding, hidden-name filtering or projected-text sorting.
Parts is a retained frozen record of five exact ordinary child identities:

| Slot | Ordinary control |
|---|---|
| up | Button("Up") |
| files | ListBox with label "Files" |
| name | TextBox("Name") |
| accept | Button("Open") or Button("Save As") |
| cancel | Button("Cancel") |

Mode and parts identities are fixed for life. Files items retain exact observed
entry records as values; directory labels append slash. Links/other/nonportable
components disabled, not discarded. setDirectory validates and prepares whole
replacement observation, list and Name before non-suspending local commit.
Retain children, establish fresh snapshot even for equal data, reset selection
and message null, restore initial Name focus at refresh. No callback or Screen
operation. Exact associated ListBox items snapshot must remain coherent with
current directory snapshot. Direct mutation outside compound constraints is
not a second replacement protocol; preflight/submit/request validate coherence
and domains. Structural substitutes obey fixed identities, canonical ordering,
immutable snapshots and stable non-suspending query contract. Message null or
§2 text possibly empty; setMessage validates before mutation, returns receiver.
Initial message null.

### 16.2 Exact Name bound and editing

Name stores an exact raw String intended as portable relative text.
Constructor and setDirectory validate the String and the same raw size bound
as editing; they do not interpret path grammar. Empty or temporarily invalid
text may remain as field data, but cannot emit an intent through submit.
A valid nonempty relative payload may end in one directory-intent slash.
Payload bound 1,048,576 UTF-8 bytes inclusive. A final
ASCII slash is counted separately: raw Name of 1,048,577 bytes passes the size
predicate only when final byte is slash and preceding payload has exactly
1,048,576 bytes. All larger values and other over-limit values fail. Grammar
admission remains independent of the size predicate.

Apply the same size predicate to initialization, setDirectory, internal
selection-to-Name copy, external field validation and prospective user edits.
Editing may contain temporary invalid grammar; over-limit edit consumes with
diagnostic and no mutation of raw text/caret. Adding/removing single marker at
payload boundary does not truncate or disable otherwise admitted directory.
Repeated trailing slashes fail submission. Standalone TextBox is unbounded.

### 16.3 Presentation and layout

Only whole desktop-overlay root, one outer title frame. Plain natural inner
extent is 56 columns by 17 rows, minimum 26 by ten subject to measured
minimum. Modern adds one inner bottom padding row (natural height 18,
minimum 11 subject to measured minimum). Let H be the usable content height:
the full inner height in plain, the inner height minus one in modern. For
content height H, zero-based rows:

| Row | Content |
|---|---|
| 0 | Read-only Location and Up |
| 1 | Separation |
| 2 through H-4 inclusive | Bordered Files ListBox |
| H-3 | Name TextBox |
| H-2 | Diagnostic |
| H-1 | Ordinary accept/Cancel Buttons |

Files region H-5 rows including borders, H-7 visible rows. Reuse ordinary
ListBox/TextBox/Button kernels. Read-only location/message fit via shared raw
projection. A clipped message keeps its leading complete tokens; a clipped
location keeps its whole `Location: ` caption, then the ASCII tilde and the
longest suffix of complete projected tokens of the location that fits, so the
end of the actual location stays visible. Root display `/` is not a host absolute path. Empty/unavailable
notices are distinct, never selectable entries or fake parent. Up retains
ordinary semantic label/identity with visual `↑`/`^` arrow; its modern face
is exactly one space, the admitted single-cell arrow and one space (three
cells), inset one cell from the inner left edge. Modern accept and Cancel
reserve one cell after the last Button and one blank inner row beneath them;
width admission accounts for the required margins. Plain retains the
previous Button faces and positioning. At root Up is disabled and excluded
from focus/action using existing Button eligibility, no mandatory new enabled
query. Initial Name focus; Tab cycles eligible Up, Files, Name,
accept, Cancel. Directory replacement retires stale capture/viewport and
restores Name focus.

Choose enabled regular item copies raw name; choose enabled directory copies
raw name plus slash. Internal change callback issues no application request.
Activate visible enabled regular entry emits accept; directory emits navigate.
Use exact portable child component, never displayed text. Disabled entries
never choose/activate. Up requests exact parent only outside root. Nonportable
component characters remain inspectable by reversible projection, not Path
syntax inferred from escaped captions.

### 16.4 Submission, callbacks and custody

submit observes coherent exact current snapshot and raw Name. Nonempty valid
portable relative path emits accept via Paths.parse and Paths.join(current
directory, parsed path). One final slash instead emits navigate for its valid
nonempty relative prefix. Marker not a component. Reject empty, absolute,
repeated separators/trailing slashes, `.`/`..`, backslash, colon, NUL or other
invalid portable grammar. Root reached via Up. Validate pure grammar before
parse, never catch broad operational Error to classify invalid input. Invalid
input updates diagnostic and answers null without action. Valid input invokes
exact request once. No trimming, shell expansion, escape interpretation or
normalization. A valid typed file intent is not rejected solely because stale
listing reports directory/link/other; actual caller/provider determines kind
and eligibility. List activation remains restricted to observed eligible items.

request admits navigate or accept, genuine portable Path, root only for
navigate. Invokes exact stored action locally once with fresh frozen
`{kind, path, snapshot}` carrying exact current retained snapshot. Return exact
normal result including Future without awaiting. cancel invokes exact stored
cancel once with zero arguments and returns exact result. Abnormal exits
propagate. Programmatic setDirectory, draw, focus, scroll and projection issue
no request. Stale snapshot/holder invalidates hits before callbacks.

For overlay install require both explicit accept/cancel arguments null; use
chooser.submit()/cancel() and mode default title when title null (§14.8).
Visible Name Enter and accept Button submit; Cancel Button, title close and
eligible Escape cancel. No-fit retains exact visible cancellation affordance
rule. No callback result implicitly clears, accepts another control or changes
membership. No hidden acceptance or title close.

### 16.5 Application authority boundary

Caller owns explicit Filesystem and observes complete finite entries Future
(FILESYSTEM §20.4.2) outside desktop guard. Record exact request during callback;
process effects after handle returns. Verify current modal/session/snapshot
before response/effect. Initial listing failure/oversize may show unavailable
snapshot plus diagnostic; typed intent remains available. Navigation failure
retains previous successful directory/field with diagnostic. Successful admitted
listing uses setDirectory. No enumeration, stat per item, recursive traversal,
hidden worker, refresh timer or new provider operation in chooser. Synchronous
await outside guard does not promise responsive Escape.

Intent is not existence, kind, access, reservation or overwrite authorization.
Caller/provider authoritative checks remain. Editor can activate already-open
exact Path before filesystem operation. Preserve bounded reads, missing-file
in-memory creation only, Save As exclusive new-target publication, existing-open
conflict, D296 assurance and D297 interruption/receipt/cleanup semantics. No
implicit overwrite, broader grant or clipboard. No generic file manager,
editable combo, typeahead, filtering, on-demand provider, multiselect or new
framework is introduced.

## 17. Managed caret, rich editing and explicit activation (D303-C1-R2)

### 17.1 Caret preference and publication

`caret` admits exactly `null` (the default), `"barUnderline"`, `"bar"` and
`"blinkingBar"`; any other value signals an ordinary Error inside the guard
before construction, preflight or acquisition. The preference is set once per
presentation; there is no per-widget preference. `null` keeps every previous
contract, local state, object slot and Screen acquisition exactly.

A presentation with a non-null preference never paints a character that
simulates a bar: the caret of a focused TextBox or EditorView is the lead cell
that a terminal managed cursor (TERMINAL §4.5) should mark. Its style is the
preference, except `"block"` for a holder in overwrite mode. Exactly one
descriptor may contribute per presentation; it is derived from the geometry
actually painted and never designates a continuation cell, clipped content,
an ineligible or unfocused control, a cell outside the viewport, a cell under
an open popup, menu, overlay or another window, or a region without
interaction custody.

- `presentationOn(..., caret)` and `editorOn(..., caret)` with a non-null
  preference additionally answer `caret()`: `null` or a fresh frozen ordinary
  `{ row, column, style }` of the last eligible successfully completed draw.
  It never publishes and does not change the results of `draw` or `handle`.
  It is invalidated by every consumed event, a resize, a failed or no-fit
  draw, an incompatible geometry, an effective enablement or style change, a
  focus, popup or overlay change and custody loss. A `null` poll or an
  unconsumed event leaves a still eligible descriptor in place.
  The descriptor physically published earlier remains until the owner's next
  `present`.
- `desktopOn(..., caret)` adds `caret()` with the same contract over the last
  completed frame, valid exactly while that frame is eligible: the focused
  target of the interactive holder (the overlay, otherwise the visible active
  window), never while a menu is open or a layout gesture owns the desktop,
  and only when the cell lies in that target's own painted region and that
  region is the topmost one at the cell. A legacy desktop keeps exactly its
  previous public surface: no `caret`, `setEditMode` or `editMode`. The desktop never
  publishes the physical cursor; the caller supplies `desktop.caret()` to its
  single `screen.present(cursor:)`.
- `showModal(..., caret)` with a non-null preference acquires its Screen with
  `cursor: "managed"` and `editingKeys: true`, keeping the existing color
  arguments, and every successful recomposition publishes
  `screen.present(cursor: descriptor)`. A legacy modal keeps
  `screen.present()`. `showOn` borrows: with a non-null preference the
  caller's Screen must be managed; no supplementary publication hides the
  cursor on exit.
- Borrowed variants never acquire, close or query the capabilities of the
  Screen during construction and never change the caller's custody.

### 17.2 Rich TextBox

`TextBox(label, text: "", editing: true, history: null)` answers role
`"editableTextBox"` and exposes:

```text
label() text() setText(value) revision() selection() select(anchor, caret)
replaceSelection(text) replaceRange(start, end, text) undo() redo()
history() setHistory(values)
```

Its state lives in ordinary local slots of the receiver. Text is any admitted
String, including controls; there is no general document limit. The initial
selection is collapsed at the end and the revision is zero. `select`,
`replaceSelection`, `replaceRange`, `undo` and `redo` follow the Editor
contract (§11) through the same transaction and inverse history (128 entries,
4,194,304 logical payload octets; an edit larger than the budget is applied and
leaves an empty history barrier, never a partial inverse). `setText` admits the
exact String, collapses the selection at the end, empties the edit history even
for identical content, increments the revision only on changed content and
keeps the committed-entry history.

`history` is `null` or a genuine Array of at most 128 Strings of at most
4,194,304 UTF-8 octets in total; order and duplicates are kept in a fresh
frozen snapshot independent of the supplied Array. `setHistory` validates
completely before publishing. Entries are never recorded, persisted or shared
implicitly. A non-null `history` with `editing: false` signals an ordinary
Error.

Presentation of a rich TextBox keeps the model as the only owner of selection
and revision; the holder owns only the reversible single-line projection, the
horizontal viewport following the caret and its insert/overwrite mode
(initially insert, never stored in the model). Left/Right/Home/End move by
grapheme; `shiftLeft`, `shiftRight`, `shiftHome` and `shiftEnd` extend;
the shifted vertical keys have no meaning in a single line and are not consumed;
Backspace/Delete remove the selection or one adjacent grapheme; `insert`
toggles the mode and `undo` and `redo` apply one model change. Single-line
fields (including the FileChooser Name) do not display `INS` or `OVR` and
reserve no mode-indicator cells. With a managed caret, insert uses the chosen
bar preference and overwrite uses the block; without a managed caret there
is no additional mode indicator. The multiline editor retains its status
indicator. A desktop left press inside the
editable value positions the caret and a drag of the same button extends the
selection through the desktop's single capture, which a redraw keeps only
while the field's region and revision are unchanged. Enter keeps dialog
acceptance and Tab focus traversal.

With a nonempty committed-entry history, Down opens it in the presenter's
existing popup custody; navigation changes only the preview; Enter recalls the
previewed entry as one replacement of the whole text of the original owner,
revalidated by identity and exact snapshot, and does not accept the dialog;
Escape closes without change; Tab closes and traverses. Entries are projected
raw, controls included, in order with duplicates. Down is consumed only when
the popup actually opens. The popup is retired when the snapshot, holder,
geometry or custody changes. A structurally supplied history must respect the
128-entry and 4 MiB budgets; its snapshot identity is retained. The
validation of a previously observed node of the same holder may be reused only
for the same snapshot of a genuine TextBox (always a frozen snapshot of its
own); a structural substitute's history is validated on every read.

Rich and basic roles are distinct structural identities: a change between
`textBox` and `editableTextBox`, or `editorView` and `editableEditorView`, is
an incompatible structure, never a reused holder. A basic EditorView requires
`admitInsertion` and is never asked for `replaceRange` or `admitEdit`; an
editable one requires `replaceRange` and `admitEdit` and is never asked for
`admitInsertion`.

### 17.3 Prospective editing

Introducing text uses one rule for Editor and rich TextBox presentations: a
nonempty selection is replaced; otherwise insert uses the empty range at the
caret, and overwrite replaces the next complete grapheme of the same logical
line, never a line terminator or the end, and never when the text joins the
preceding grapheme under the canonical segmentation (combining marks,
regional indicators, ZWJ sequences). Enter, Tab and explicit paste always
insert. The prospective size subtracts the substituted payload, so an
equal-cost overwrite of a 1,048,576-octet Editor is admitted.

`editorOn(..., editing: true)` requires the `replaceRange` model contract,
adds the Insert toggle, Shift selection, undo and redo keys (`shiftUp`,
`shiftDown`, `shiftPageUp` and `shiftPageDown` extend the selection by exactly
the movement of the unshifted key, keeping the desired column) and leads its
status with the fixed `INS`/`OVR` indicator; `editing: false` keeps the
previous layout. In a desktop an `"editableEditorView"` (§13) routes text,
Enter and Tab through `admitEdit`: the model identity, text, revision,
selection, holder mode and target eligibility are captured, the range is
prepared, the callback is invoked once, the capture is revalidated and only a
`true` answer over an unchanged state performs one `replaceRange`; a `false`
answer consumes without editing. No callback is invoked for navigation,
deletion, undo or redo.

The desktop of a non-null preference adds `setEditMode(view, mode)` (mode
exactly `"insert"` or `"overwrite"`, answering the desktop) and
`editMode(view)`, for the exact registered rich EditorView or rich TextBox,
whose mode lives in its existing presentation holder. The mode
persists across redraws and compatible activations, starts as insert for a new
membership, and a change invalidates the frame and an incompatible capture.

### 17.4 FileChooser location and rich Name

`location` is `null` or a caller-asserted nonempty raw String of at most
1 MiB UTF-8 used only for presentation; the chooser never interprets the host
absolute grammar nor consults realpath, environment, home, a Filesystem or a
provider. A null location keeps the exact two-slot snapshot; a known one uses
a frozen three-slot `{directory, entries, location}` snapshot. `setDirectory`
without a location, or with `null`, removes the previous one. The rich
presentation of an unknown location states that the absolute location is
unavailable and shows the relative directory first (`.` for the granted root,
never `/`, followed by `(absolute unavailable)`); a known one is projected verbatim, and removing it removes it
from the presentation. A basic chooser keeps its historical caption, in which
`/` names the granted portable root and never a host absolute location. Up is available exactly when the granted directory has a
portable parent.

`editing: true` builds the Name as a rich TextBox under the chooser size rule
(1 MiB UTF-8 plus one final slash) for every prospective mutation, including
direct model calls, undo, redo, history recall and copied selections. The five
fixed part identities are unchanged. `setDirectory` prepares the complete new
Name state as `setText` would and publishes it with the other prepared states;
a failure leaves the directory, entries, location, Name, selection, revision,
edit history, diagnostic and child identities unchanged.

### 17.5 Explicit ListBox double-click

`doubleClickMs` admits `null` or a positive Integer. `null` keeps the exact
previous behavior and allocates no tracking state. Otherwise the desktop
answers `handle(event, observedAt: null)`, where `observedAt` is a
caller-supplied monotonic sample in nanoseconds; the desktop never reads a
clock, the Screen clock or Timing. A sample is admitted before any gesture
effect, after the event's structural admission: a negative, non-Integer or
decreasing sample signals an ordinary Error. A `null` poll keeps a pair; a real
event without a sample retires it. A click is a left press and release of the
same cell on an enabled ListBox row. A first click chooses the row once; after
its normal return it becomes a candidate that the next successfully committed
frame arms only when the holder is still registered and interactive, the
ListBox is focused, its snapshot, item and committed selection are unchanged,
no menu is open and the gesture cell still lies in that row's topmost region
with the same row geometry and list viewport (the committed selection may
differ from the one drawn before the first choose). The press and release of
each click must belong to the same holder, snapshot, index and item.
A redraw of the same content keeps an armed pair. A second click on the same
cell, with at most `doubleClickMs` between the two release samples (inclusive,
compared without overflow), activates once without choosing again and retires
the pair; a third click starts another pair. Any other event, drag, wheel,
other button, press elsewhere, release without an owning press, resize,
active-window, focus, menu, overlay, snapshot, selection or geometry change,
cancelled gesture, failed draw and any abnormal callback exit retires it. There is no
timer: expiry is evaluated at the next relevant gesture. ComboBox, RadioGroup
and Enter activation are unchanged.

### 17.6 Appearance

Disabled menu items keep an attenuated, distinguishable mnemonic accent in
normal and selected states under the modern appearance, declared in the
`colorPairs` plan before painting; the accent never splits a grapheme and never
makes a disabled item activatable. The resize grip shows the pressed feedback
while, and only while, a resize capture of that window owns it, by pointer or
keyboard; release, cancellation and geometry invalidation remove it and keep
the provisional rollback.
