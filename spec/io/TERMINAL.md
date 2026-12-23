# Protos Terminal Screen v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-14

This document is the single normative owner of the ordinary Standard Library
MODULE `std:terminal/screen` (D260-B1 with its approved PLAT078-A1 RootActor
ownership and exclusivity amendment). It defines an initial interactive
terminal Screen: explicit acquisition of the operating-system controlling
terminal, a pending logical cell image, explicit presentation, synchronous
event polling and deterministic close.

The module adds no Core type, no Prelude binding and no general-purpose
terminal control protocol. Raw terminal control and general curses-style APIs
remain outside Core (`IO_CORE.md` §1). Native libraries, symbols, layouts and
foreign-function signatures used by an implementation are not part of this
contract.

---

## 1. Module surface

```protos
Screen: import("std:terminal/screen")
```

The MODULE exports exactly:

```protos
Screen.openControlling(mouse: "none", keys: "basic", colorPairs: null,
    cursor: "legacy", editingKeys: false, controlKeys: false)
Screen.ScreenError
```

A Screen answered by `openControlling()` supports exactly:

```protos
screen.size()
screen.textWidth(text, allowUnsupported: false)
screen.clear()
screen.put(row, column, text, foreground: "default",
    background: "default", reverse: false)
screen.present(forceRedraw: false, cursor: null)
screen.nextEvent(timeoutMs)
screen.close()
```

`ScreenError` is an ordinary Error prototype whose immediate delegation parent
is `Error` (`../semantics/ERRORS.md`). It is neither a Core nor a Prelude
prototype.

## 2. Import, authority and acquisition

### 2.1 Inert import

Importing the MODULE loads no native library, acquires no terminal, changes no
terminal state and acquires no native authority. Import is admitted in every
Actor.

### 2.2 Explicit controlling-terminal acquisition

`openControlling(mouse: "none", keys: "basic", colorPairs: null, cursor: "legacy",
editingKeys: false, controlKeys: false)` explicitly acquires the operating-system controlling
terminal of the native operating-system process. Neither the Protos Process
standard input nor its standard output establishes controlling-terminal
availability, and neither is used as a substitute for it. There is no ANSI,
`TextWriter` or standard-output fallback.

When no controlling terminal is available, acquisition signals `ScreenError`
with kind `"noTerminal"`. When the terminal or its environment cannot be
driven by the supported backend, acquisition signals `ScreenError` with kind
`"unsupported"`.

The optional named argument `mouse` admits exactly the Strings `"none"`
(the default), `"buttons"` and `"drag"`. Every other value signals an ordinary
Error before native resources are acquired. `"none"` preserves existing input
behavior and does not activate mouse reporting. `"buttons"` explicitly requests
elementary mouse reporting for the acquired Screen's lifetime. `"drag"`
explicitly requests elementary mouse reporting plus identified button-motion
reports (§7.5) for the acquired Screen's lifetime. If the backend cannot
support the requested profile, or cannot establish it during acquisition,
acquisition signals `ScreenError` with operation `"openControlling"` and kind
`"unsupported"`, unless an existing foreign or earlier primary Error applies
(§2.3, §2.6); it never silently downgrades `"drag"` to `"buttons"` or
`"none"`, nor `"buttons"` to `"none"`. Reporting is restored during close or
failed-acquisition cleanup (§9).

The optional named argument `keys` admits exactly the Strings `"basic"`
(default), `"editing"` and `"desktop"`. Other values signal ordinary Error
before native resource acquisition. Editing extends only the recognized native
key names listed in §7.2; desktop includes every editing key and extends them
only with the native function keys and BackTab listed in §7.2. Mouse,
exclusivity, availability and lifecycle remain unchanged.

The optional named argument `colorPairs` (D301-C1-R1) admits exactly `null`
(the default) or a genuine Array of between 0 and 256 declarations inclusive.
Each declaration is a genuine Array of exactly two elements, a foreground and
a background, each a color admitted by §6. The 256 limit applies to the
original number of declarations, before deduplication. Any other value, any
invalid declaration (wherever it occurs) and any inadmissible color signal an
ordinary Error before native resources are acquired. Both colors are
canonicalized (§6.1); declarations are deduplicated by canonical pair keeping
the first appearance. The Screen retains a private frozen copy and no
dependency on the caller's Arrays: later mutation of those Arrays has no
effect. `null` and an empty Array preserve the acquisition of a Screen without
a plan: no additional query or native operation is performed. The plan only
prepares representation (§6.3); it never restricts which admitted colors
`put` accepts.

The optional named argument `cursor` (D303-C1-R2) admits exactly the Strings
`"legacy"` (the default) and `"managed"`. `"legacy"` preserves the previous
cursor behavior exactly: no additional capability is queried, no cursor
operation or sequence is added and `present` admits only a `null` cursor.
`"managed"` requests the managed cursor profile of §4.5: during acquisition
the backend queries, once, the required cursor visibility control and reverse
rendition, the optional native cursor shapes and native underline, and the
`ncv` and `xmc` terminal numbers, then hides the physical cursor. A declared
absence of required support, or a positive magic-cookie glitch on a terminal
without native shapes, signals `ScreenError` with operation
`"openControlling"` and kind `"unsupported"`; absent optional support only
degrades rendition (§4.5). A declared absence is never confused with a
foreign binding or invocation failure, whose identity is preserved (§2.3). A
failed managed acquisition is cleaned up as in §2.6 and is never retried as a
legacy acquisition.

The optional named argument `editingKeys` admits exactly a Boolean (default
`false`). `true` additionally recognizes the optional native editing keys of
§7.2 under every `keys` profile; `false` keeps every profile unchanged.

The optional named argument `controlKeys` admits exactly a Boolean (default
`false`). `true` additionally recognizes the Ctrl+letter keys of §7.2 under
every `keys` profile. For the lifetime of that Screen only, the backend
disables the terminal's suspension character and its output flow control, so
Ctrl+Z, Ctrl+S and Ctrl+Q are input instead of terminal commands; the
interruption character is unchanged and Ctrl+C keeps interrupting. The original
terminal mode is restored during close or failed-acquisition cleanup (§9). If
the terminal does not confirm the change, acquisition signals `ScreenError`
with operation `"openControlling"` and kind `"unsupported"`. `false` changes
no terminal mode and no input mapping.

The `mouse`, `keys`, `colorPairs`, `cursor`, `editingKeys` and `controlKeys`
arguments are independent: every admitted combination is admitted. They are
validated in that order, and all six completely, before exclusivity (`"busy"`), native
authorization or any native resource acquisition.

### 2.3 Host authority

The existing host native-library authorization applies unchanged
(`../semantics/FFI.md`). Acquisition requires the host to authorize the native
libraries the backend uses. Foreign-library authorization, availability and
binding failures keep their existing `ForeignError` or ordinary `Error`
categories; they are not converted into `ScreenError`.

### 2.4 RootActor ownership and exclusivity

Only the Process's RootActor may acquire a Screen. Acquisition from any other
Actor signals an ordinary `Error` (immediate parent `Error`) before any native
operation is entered.

Each successful acquisition answers a fresh Screen identity. At most one
Screen is active per Protos Process: while a Screen is active, a further
`openControlling()` signals `ScreenError` with kind `"busy"` before any native
operation is entered. A Screen stops being active only through its close
lifecycle (§9).

Independent Protos Processes or Contexts that share the same native
operating-system process state are coordinated by the host. Protos gives no
exclusivity guarantee against external operating-system processes that use the
same terminal.

### 2.5 Non-transferability

A Screen is non-transferable, non-delegable and never automatically proxied
(`../concurrency/ACTORS.md` §24L). Geometry and event objects answered by a
Screen are ordinary frozen data and are transferable.

### 2.6 Partial acquisition

Acquisition is transactional. If any acquisition stage fails, every resource
already acquired is released in reverse dependency order and the primary
failure is signaled; a later cleanup failure never replaces it. A partially
acquired Screen is never answered. When that cleanup leaves terminal
restoration or controlling-terminal retirement uncertain, later
`openControlling()` invocations may signal `ScreenError` with kind `"busy"`
(§9).

## 3. Geometry

Coordinates are zero-based `(row, column)` pairs.

`size()` answers a fresh frozen ordinary object whose local slots are exactly
`rows` and `columns`, each an exact positive Integer. A terminal whose
observed geometry has no rows or no columns is unsupported: acquisition, or
the resize that observes it, signals `ScreenError` with kind `"unsupported"`. Both values belong to one coherent
observation, the logical geometry of the Screen. A size observation does not
guarantee that the physical terminal dimensions remain unchanged.

The logical geometry is established at acquisition and changes only when a
recognized resize event is answered (§7.4).

## 4. Logical cells

A Screen maintains one pending logical image of `rows × columns` cells in its
current logical geometry. Each cell is empty, holds the leading cell of one
grapheme, or is the continuation cell of a two-column grapheme.

### 4.1 clear

`clear()` empties every cell of the pending logical image and answers the
receiver. It does not publish physical output.

### 4.2 put

`put(row, column, text, foreground: "default", background: "default", reverse: false)`
writes `text` into the pending logical image starting at `(row, column)` and
answers the receiver. It does not publish physical output.

Admission validates the complete argument domain before any logical mutation:

- `row` is an exact Integer with `0 <= row < rows`;
- `column` is an exact Integer with `0 <= column < columns`;
- `text` is a String admitted by §5 in its entirety;
- `foreground` and `background` are independently colors admitted by §6;
- `reverse` is exactly Boolean `true` or `false`.

Any violation signals an ordinary `Error` and leaves the pending image
unchanged. Admission includes all style arguments even for empty text or a
suffix that will be clipped. No coercion is performed; the only normalization
is the canonical color identity of §6.1, which is internal to the Screen.
Existing closed-Screen and broken-Screen error precedence is unchanged.
The fourth positional argument remains the foreground.

Graphemes are placed left to right, each occupying its cell width (§5). There
is no wrapping and no scrolling. A grapheme that would extend past the right
boundary is not placed, and no later grapheme of the same text is placed: a
two-column grapheme is never partially placed. Empty text changes nothing.

Placing a grapheme over either cell of a previous two-column grapheme clears
the complete footprint and style of that previous grapheme. No half grapheme
and no continuation cell without its leading cell remains.

### 4.3 present

`present()` explicitly requests physical publication of the pending logical
image and answers the receiver. Neither drawing nor `nextEvent()` publishes
pending content implicitly. The pending image is unchanged by presentation.

A presentation failure signals `ScreenError` with kind `"render"`. A failed
presentation may already have emitted a prefix of its output and promises no
rollback. After a presentation failure, `clear`, `put`, `textWidth` and `present` signal
`ScreenError` with kind `"render"`; `size`, `nextEvent` and `close` remain
available, except that `nextEvent` of a drag Screen whose presentation left
button-motion reporting uncertain signals `ScreenError` with kind `"input"`
(§9).

`present` accepts one optional argument `forceRedraw`, positionally or by name,
whose default is `false`. Open and drawable state is checked first, exactly as
for `put`: after close cutover `present` signals `IOLifecycleError`, and after
a failed presentation it signals `ScreenError` with kind `"render"`, whatever
the argument. Then `forceRedraw` must be exactly `true` or `false`; any other
value signals ordinary `Error` (immediate parent `Error`) before any physical
output or backend operation.

Omitted or `false`, presentation behaves exactly as described above. `true`
additionally requests complete physical publication of the pending logical
image: every cell of the terminal is republished from that image even when the
implementation believes the physical terminal already shows it, so output
written to the terminal by another writer before this presentation is
repaired. A forced presentation does not change the pending cells, their
styles, the logical geometry, pending or queued input, resize state or Screen
ownership, and answers the receiver. Failure, the irreversible failed-render
state and cleanup are exactly those of an ordinary presentation; there is no
retry. A forced presentation is not atomic with respect to concurrent external
writes to the terminal: output written while or after it is published is not
prevented and is repaired only by a later complete presentation. The backend
mechanism used to request complete publication is not part of this contract.

`present` accepts a second optional argument `cursor`, positionally or by
name, whose default is `null`. It is admitted after the open, drawable and
`forceRedraw` checks, completely and before any physical output or backend
operation; an inadmissible value signals ordinary `Error`, produces no output
and leaves the Screen drawable. It is exactly `null` or, on a managed Screen
only, an ordinary Object whose immediate parent is `Object` with exactly the
three local slots `row`, `column` and `style`: `row` and `column` exact
Integers addressing a cell of the logical geometry that is not the
continuation cell of a two-column grapheme, and `style` exactly one of
`"barUnderline"`, `"bar"`, `"blinkingBar"` and `"block"`. A non-null cursor on
a legacy Screen signals ordinary `Error`. The admitted values are copied; the
descriptor belongs to that publication only and is never retained in, nor
changes, the pending logical image (§4.5).

### 4.4 Text width

`textWidth(text, allowUnsupported: false)` synchronously answers the exact nonnegative semantic Integer
sum of the logical column widths of all admitted grapheme clusters of the
complete String, before clipping. Empty text answers zero. The result is
ordinary transferable data; it is not a byte, scalar or grapheme count, pixel
width, absolute cursor position or net count of changed cells. In strict mode there is no
sentinel, saturation, native-sized coercion or integer overflow.

The operation uses exactly the same Unicode 17.0.0 segmentation, complete
String admission, representability and backend width policy as `put` (§5).
In default strict mode, non-Strings, controls and unsupported graphemes signal ordinary `Error`
(immediate parent `Error`), including invalid suffixes beyond the Screen
geometry. There is no implicit textual conversion, normalization, substitution,
truncation or partial answer. Ambiguous widths follow the receiving Screen's
existing policy, shared with drawing for that Screen's lifetime.

`allowUnsupported` admits exactly canonical Boolean false (default) or true;
validate the String and Boolean after availability and before measurement.
With false, admission and ordinary Error behavior remain exactly as above.
With true, admitted text answers the identical Integer (empty text zero), while
an actual representability refusal by the same classifier answers canonical
null for the complete String, never a partial width. No Error is caught or
classified to obtain null: operational, provider, foreign and lifecycle failures
propagate with their existing identity and precedence. Locale restoration is
mandatory before null can reach the caller; failed restoration after a normal
null signals the corresponding restore ScreenError. An already-primary Error
retains precedence over restoration failure. `put` remains strictly unchanged.

Width is independent of geometry, drawing position, foreground, pending image
and resize. Measurement does not modify pending cells, present output, consume
input, process resize or move the physical cursor. Existing private caches and
authorized locale and backend width calls may be used. RootActor custody,
non-transferability and exclusivity of the Screen, and inert module import,
remain unchanged (§2).

Availability is identical to `put`: open/drawable state is checked before
argument validation. After close cutover, measurement signals a fresh
`IOLifecycleError`; after failed presentation it signals `ScreenError` with
kind `"render"`. Locale installation failure also signals kind `"render"`;
locale restoration failure signals kind `"restore"` when no primary failure
exists. Every `ScreenError` specifically created for measurement has operation
`"textWidth"`. Primary Error precedence, existing foreign failure categories
(§2.3), uncertain locale custody and cleanup remain unchanged. Measurement
failure does not itself establish a failed presentation.

There is no guarantee of additive width across arbitrary scalar boundaries:
admission and segmentation apply to the complete String. Identical physical
rendering across terminal emulators is not promised. This adds no public
fitting, truncation, word wrapping or detached width policy; `put` clipping
and overwrite rules remain unchanged.

### 4.5 Managed cursor

A managed Screen hides the physical cursor while it paints every
presentation, publishes the unchanged pending image, positions the physical
cursor on the lead cell named by the admitted descriptor and refreshes,
re-establishes the drag profile when selected (§9), then shows the cursor with
normal visibility and only then requests the native shape: the shape is the
last cursor configuration of the publication, so no later visibility request
can reset it (for example a blinking request). A `null` cursor leaves the
physical cursor hidden and marks no cell. Each publication withdraws any mark
of a previous one, including when the position changes or the cursor becomes
`null`; `forceRedraw: true` reasserts the requested physical state.

Required support is reverse rendition and the ability to hide the cursor and
restore normal visibility; acquisition establishes both. When the terminal
declares the exact conventional shape sequences (`Ss` of the form
`ESC [ %p1%d SPACE q` and `Se` exactly `ESC [ 2 SPACE q`), the styles select
native shapes: `"bar"` a steady bar, `"blinkingBar"` a blinking bar, `"block"`
a steady block and `"barUnderline"` a steady bar plus native underline of the
cell under the cursor. Underline is added only where it is declared compatible:
the terminal supports it, its `ncv` bit 2 does not forbid it with the cell's
non-default colors, the cell is not reversed (no declaration establishes that
combination) and no magic-cookie glitch applies; otherwise the cue degrades to
the bar alone. Only the fixed sequences are ever emitted; terminfo strings are
compared, never written. Without native shapes the physical cursor stays hidden
and the cell under the cursor shows its pending rendition with reverse
toggled; when reverse is incompatible with its color pair (`ncv` bit 4) pair
zero is used. A positive magic-cookie glitch is admitted only with native
shapes (which need no attribute cue); otherwise acquisition is refused. An
empty cell is shown as a space in the default rendition. A two-column
grapheme is marked only through its lead cell and is never split. Colors are
never changed to force underline, and no pair is prepared after acquisition.

Underline and the reverse toggle are physical properties of a single
publication; there is no general underline attribute, no `setCursor` and no
cursor-mode query. The input pad is independent of the physical cursor.
A failed visibility, shape, write or flush operation is a presentation failure
(§4.3) with kind `"render"` and preserved foreign identity. The reset owed at
close (§9) arises only once a shape request was attempted.

## 5. Unicode text

Text is segmented into graphemes by the Unicode 17.0.0 default extended
grapheme-cluster boundary rules. Core `String.size` and `String.at` remain
scalar-based (`../semantics/VALUES_AND_COLLECTIONS.md`). The shared public
boundary contract is owned there under **Standard Library grapheme boundaries**.

A grapheme is admitted only when the backend can represent it in a terminal
cell:

- narrow ASCII graphics occupy one column;
- an unequivocally wide or fullwidth grapheme occupies two columns;
- other admitted graphemes occupy one column, except that the width of an
  East Asian ambiguous-width grapheme may depend on the terminal backend and is
  consistent for the duration of one Screen;
- a supported combining mark is associated with its valid preceding base
  within one grapheme and occupies no column of its own.

A bounded exception admits exactly these modern Hangul forms as one grapheme:

- L + V, with L in U+1100–U+1112 and V in U+1161–U+1175;
- L + V + T, with those L and V ranges and T in U+11A8–U+11C2;
- LV + T, with T in U+11A8–U+11C2 and LV a precomposed syllable in
  U+AC00–U+D7A3 whose scalar offset from U+AC00 is divisible by 28.

Each form is admitted only when the first scalar has native backend width two,
every subsequent scalar has native backend width zero, and the backend can
preserve all original scalars in one cell occupant. Its logical footprint is
exactly two columns. This exception admits no additional combining marks or
other suffixes; previously admitted single-base combining graphemes retain
their existing admission conditions.

The following are rejected: C0 and C1 controls, including ESC, newlines and
tabs; standalone combining marks; graphemes of several bases (including
nonselected Hangul sequences and Indic conjuncts), except for the exact
modern Hangul forms above; emoji modifier,
variation-selector, regional-indicator and zero-width-joiner sequences; and
every other grapheme the backend cannot safely represent as one cell
occupant. Strict admission (`put` and default `textWidth`) signals an ordinary
`Error` without partial logical mutation; opt-in measurement uses §4.4.

Text is never normalized, truncated or replaced, and no grapheme is silently
substituted. Identical visual rendering across terminal emulators is not
promised.

## 6. Per-grapheme styling

### 6.1 Color domain

The optional `foreground` and `background` arguments each independently admit
exactly the Strings of the following domain (D301-C1-R1):

```text
default
black
red
green
yellow
blue
magenta
cyan
white
color0 ... color255
#rrggbb
```

`colorN` admits exactly `color` followed by the canonical decimal spelling of
an Integer from 0 to 255: no leading zero (except `color0`), sign, space or
uppercase letter. `#rrggbb` admits exactly `#` followed by six lowercase ASCII
hexadecimal digits; uppercase digits, the three-digit abbreviation, alpha and
surrounding spaces are rejected. Numbers, Booleans, `null` and objects that
merely resemble Strings are rejected. Admission inspects only Strings of
bounded length.

Within the Screen's private representation `color0` to `color7` are aliases of
`black`, `red`, `green`, `yellow`, `blue`, `magenta`, `cyan` and `white`
respectively; ordinary String equality is unchanged. An explicit RGB color
remains distinct from any palette color, including one with the same nominal
components.

`colorN` is a palette index whose actual appearance is configured by the
terminal. For approximation only, Screens use the following nominal palette:
indexes 0 to 15 are `000000 800000 008000 808000 000080 800080 008080 c0c0c0
808080 ff0000 00ff00 ffff00 0000ff ff00ff 00ffff ffffff`; index `16 + 36r +
6g + b` (r, g, b in 0..5) has components `(0, 95, 135, 175, 215, 255)[r]`
(and likewise for g and b); index `232 + k` has the gray level `8 + 10k`. The
distance between two colors is the sum of the squared component differences;
ties select the lower index.

### 6.2 Styles

The defaults are independent: `foreground: "default"` denotes the terminal's
default foreground, and `background: "default"` its default background.
`reverse` admits exactly Boolean `true` or `false`, defaults to `false`, and
requests inversion of the complete foreground/background appearance, including
terminal defaults. Reverse is a requested appearance whose absence or
approximation may depend on the backend; it is never a toggle.

Every newly written grapheme has the complete style specified by that write.
Omitted style arguments select their defaults; there is no inheritance from
previous contents or writes, persistent drawing style, transparency, coercion
or normalization. Explicitly written spaces occupy cells with their own complete
style. Empty cells have default appearance. A two-column grapheme has one
style shared by its complete footprint, with no independent continuation style.

Overwrite removes the previous footprint's contents and style (§4.2). Clipping
never partially places a grapheme or its style. Empty text creates no styled
cells. Clear and resize discard contents and styles; subsequent default writes
inherit nothing. Presentation preserves the complete pending image and its
styles, and no drawing or input operation implicitly presents it (§4.3).

On monochrome terminals every color renders as the respective terminal
default; reverse is requested independently of color availability. On color
terminals, starting color support, enabling terminal defaults and establishing
the existing eight explicit foregrounds over the default background remain
mandatory: an unsuccessful native status in this mandatory setup signals
`ScreenError` with kind `"unsupported"` during acquisition.

### 6.3 Physical pair preparation

All physical color pairs are prepared during acquisition, never during `put`,
`present`, `clear`, resize or forced redraw, and are never redefined, recycled
or reused for another combination after a failed attempt.

1. Pair 0 is default over default. The existing 80 basic initializations are
   unchanged in order and outcome: pairs 1 to 8 are the basic foregrounds over
   default (mandatory), 9 to 16 default over each basic background and 17 to
   80 the 64 basic combinations (optional).
2. With a nonempty plan, the Screen then prepares each additional (non-basic)
   declared foreground over default, by first appearance, and then each
   declared pair, by first appearance.

A combination whose native values equal an already established pair reuses
that pair; one equal to a rejected attempt, including a rejected basic pair,
is not attempted again. A new identifier is consumed only by a new attempt.
The backend's reported pair count is not proof of pair availability or refusal:
for each new bounded attempt, its actual initialization status determines
whether the pair is established. This includes the backend's handling of
pairs with a terminal-default component.
At most 256 additional foreground attempts and 256 declared-pair attempts
are made: at most 592 initialization attempts and 593 physical pair
identities including pair 0. These bounds describe resources managed by the
Screen, not every internal allocation of the backend.

Native representation follows a conservatively established terminal profile.
Under a recognized conventional 256-color profile an RGB color uses the nearest
index from 16 to 255; under 16- or 8-color profiles the nearest of the indexes
0 to 15 or 0 to 7. Under a recognized direct 24-bit profile with a reserved
index prefix R (8, 16 or 256), indexes below R keep their indexed identity;
other indexes use their nominal RGB; an RGB color is packed as
`r * 65536 + g * 256 + b`, and when that value is below R it is replaced by
the nearest representable RGB (candidates R when R < 256, and `256 + b`; ties
select the smaller packed value). A packed RGB value is never reinterpreted as
a palette index. Unknown, ambiguous and non-conventional profiles (including
88 colors) use only the basic representation. A terminal's color count alone
never establishes RGB support.

### 6.4 Rendition

Basic combinations keep the D284 rendition exactly: the established basic
pair, otherwise the requested foreground over the default background, or both
terminal defaults when the requested foreground is default. Other
combinations use, in order: the established declared pair; the prepared
foreground over default; the nearest of the eight basic foregrounds (by the
nominal palette) over default; pair 0. Reverse is always requested
independently. An undeclared extended combination remains a valid logical
style.

This bounded rendition degradation is deliberate public behavior: it never
changes the stored logical style, never fails acquisition, never depends on
drawing order and never grows any per-Screen table while drawing. The normal
rejection of an optional pair by the backend is a representation limit, not
an Error. Foreign authorization, binding, invocation, render, locale,
restoration and release failures keep their existing categories and identity
and are never downgraded to limited-color behavior.

There are no other attributes, palette configuration operations or styled-text
arguments, and no new Screen operation. D190/D191 `Style` and `StyledText`
semantics are unaffected.

## 7. Input events

### 7.1 nextEvent

`nextEvent(timeoutMs)` admits an exact Integer `timeoutMs` with
`0 <= timeoutMs <= 2147483647`; any other value signals an ordinary `Error`.

Zero polls without waiting. A positive value requests a bounded synchronous
wait of at most approximately `timeoutMs` milliseconds, including escape
disambiguation, interruption and skipped unrecognized input. The operation
occupies the current Actor execution segment; it introduces no implicit
suspension or reentry and answers no Future.

`nextEvent` answers `null` on timeout or when no recognized event is
available. Otherwise it answers exactly one fresh frozen ordinary event from
the following shapes, or a mouse event when enabled (§7.5):

```protos
{ kind: "text", text: scalarString }
{ kind: "key", key: keyName }
{ kind: "resize", rows: rows, columns: columns }
```

A text event's `text` contains exactly one Unicode scalar, decoded without
loss.

### 7.2 Keys

With `keys: "basic"`, recognized key names are exactly:

```text
up
down
left
right
enter
escape
backspace
tab
```

Carriage return and line feed answer `enter`, Escape answers `escape`,
Backspace and DEL answer `backspace`, and horizontal tab answers `tab`. Other
controls and unrecognized keys are skipped; no event is invented for them.

With `keys: "editing"`, native Home, End, Delete, PageUp and PageDown additionally
answer `home`, `end`, `delete`, `pageUp` and `pageDown`, respectively, in the
same frozen key record format. Basic mode continues to skip these native codes.
Only keys actually recognized by the backend are reported. Editing adds no raw
mode, modifier inference, function keys, ANSI parser or control-key remapping.

With `keys: "desktop"`, every editing key name is recognized, and native
function keys F1 through F12 additionally answer exactly `f1`, `f2`, `f3`,
`f4`, `f5`, `f6`, `f7`, `f8`, `f9`, `f10`, `f11` and `f12`, and native BackTab
(Shift+Tab as recognized by the backend) answers exactly `backTab`, in the same
frozen key record format. Only these native key identities are added: function
keys outside F1 through F12, modified function-key identities and other native
codes remain unrecognized and are skipped. A key is reported only when the
backend itself recognized it as that native key; a character whose value merely
coincides with a native key identity retains its ordinary character mapping.
Basic and editing modes continue to skip these keys. Desktop adds no raw mode,
modifier inference, ANSI parser, control-key remapping or change to Tab,
Escape, Backspace, Enter or control-character handling.

With `editingKeys: true`, under any `keys` profile, the native Insert,
Shift+Left, Shift+Right, Shift+Home, Shift+End, Shift+Up, Shift+Down,
Shift+PageUp, Shift+PageDown, Undo and Redo keys (`KEY_IC`, `KEY_SLEFT`,
`KEY_SRIGHT`, `KEY_SHOME`, `KEY_SEND`, `KEY_SR`, `KEY_SF`, `KEY_SPREVIOUS`,
`KEY_SNEXT`, `KEY_UNDO` and `KEY_REDO` as recognized by the backend)
additionally answer exactly `insert`, `shiftLeft`, `shiftRight`, `shiftHome`,
`shiftEnd`, `shiftUp`, `shiftDown`, `shiftPageUp`, `shiftPageDown`, `undo` and
`redo` in the same frozen key record format. Only native keys the backend
itself recognizes are reported: no modifier slot, synthesized combination,
escape sequence or control-character remapping is added, and Ctrl+C and the
other C0 controls keep their mapping. With `editingKeys: false` these codes
remain skipped.

With `controlKeys: true`, under any `keys` profile, the C0 controls 1 through
26 additionally answer `ctrlA` through `ctrlZ` in the same frozen key record
format, except Ctrl+C, which interrupts, and Ctrl+H, Ctrl+I, Ctrl+J and Ctrl+M,
which a terminal does not distinguish from Backspace, Tab and Enter and which
keep the mapping above. Letter case and Shift are not distinguishable and no
other combination is inferred. With `controlKeys: false` these controls remain
skipped.

### 7.3 Ordering

Events follow the order recognized by the backend. Consecutive resize
observations may coalesce into one event.

### 7.4 Resize

A recognized resize event updates the logical geometry to the answered
`rows` and `columns`, and replaces the pending image with an empty image of
that geometry. The previous pending image is discarded and is not presented
implicitly; the application recomposes before presenting.

### 7.5 Mouse

A Screen acquired with `mouse: "buttons"` or `mouse: "drag"` additionally
answers fresh frozen ordinary transferable objects with exactly these eight own
slots:

```protos
{
    kind: "mouse"
    action: "press"
    row: 5
    column: 12
    button: "left"
    shift: false
    alt: false
    ctrl: false
}.freeze()
```

`action` is exactly `"press"`, `"release"`, `"scrollUp"` or `"scrollDown"`,
and additionally `"drag"` only for a Screen acquired with `mouse: "drag"`.
`button` is `"left"`, `"middle"` or `"right"` for an identified ordinary button,
and `null` for scrolling or a release whose identity is unavailable. A release
does not require an earlier press, and no held-button state or button identity
is invented.

A `"drag"` event reports one native button-motion report whose held button the
backend identified; its `button` is always `"left"`, `"middle"` or `"right"`.
A drag event does not require an earlier press, and button identity,
modifiers, gesture state, click count and releases are never inferred from
earlier reports. Motion without an identified held button (hover), motion
combined with wheel input and motion reported as a release are never answered,
and never become a press, release or text. `shift`, `alt` and `ctrl` are the Boolean indicators encoded in
that specific report. `row` and `column` are exact zero-based Integer Screen
cell coordinates, validated against logical geometry at event delivery.
Out-of-bounds reports are discarded, never clipped.

Mouse events follow the same backend recognition ordering as other events
(§7.3), without changing the pending image, cursor, focus, selection or
presentation. Resize continues to publish logical geometry only at resize
delivery (§7.4). There is no click or double-click synthesis, hover, motion
without a held identified button, horizontal wheel, pixel reporting, device
identity, focus reporting or dynamic capture. Button-motion reports exist only
under `mouse: "drag"`.

Recognized incomplete reports retain their bounded partial decoding state
across `nextEvent` calls, including a timeout. They never wait for future
report bytes beyond the current call's existing budget (§7.1), renew that
budget, introduce implicit suspension or reentry, or present pending content.
Consumed report payload is never emitted as ordinary text. Invalid reports
are discarded through their recognized grammar boundary; a new recognized
report restarts decoding, and a recognized ordinary key interrupts an incomplete
report without losing that key. Resize need not discard partial report state.
Escape or a character outside the report payload domain interrupts decoding
and retains its existing character mapping. Ordinary characters after a
permanently incomplete report cannot always be distinguished from its payload;
there is no speculative replay guarantee. Before complete report-prefix
recognition, existing backend escape disambiguation is unchanged.

The initial backend supports SGR cell-coordinate reporting on compatible
terminal and terminal-description configurations. Unsupported explicit capture
fails as specified in §2.2, including when a terminal supports mouse input
through a different protocol. The drag profile is admitted on exactly the
configurations admitted for the buttons profile, and additionally requires the
backend to establish button-motion reporting (§9).

For a complete SGR report with button code `b`, the backend removes only the
modifier bits 4 (`shift`), 8 (`alt`) and 16 (`ctrl`) from `b` before
interpreting the remaining button code; no other bit is removed. Under
`mouse: "drag"`, the remaining codes 32, 33 and 34 with final `M` answer
`"drag"` with button `"left"`, `"middle"` and `"right"`, respectively. Code 35
(motion without an identified button), any motion code with final `m`, motion
combined with a wheel code, and every other unknown button or unsupported
combination are discarded. Under `mouse: "buttons"` every motion code is
discarded. The bounded lexical parsing, field, coordinate and geometry rules
above apply unchanged to drag reports.

### 7.6 Input failure

A demonstrable input failure, as distinct from timeout, interruption or the
absence of a recognized event, signals `ScreenError` with kind `"input"`. A
recognized event already available is answered before such a failure is
reported. A zero timeout never waits, and may answer `null` after consuming
unrecognized input.

During `nextEvent`, physical terminal geometry is observed independently of
operating-system window-size notification delivery. Existing host signal
handlers are neither replaced nor consumed. Native resize notifications may
trigger observation, but are not the sole mechanism. An observation whose
dimensions equal the current logical geometry produces no resize event and
leaves the pending image unchanged. Consecutive observations may coalesce
(§7.3); geometry observation remains subject to the synchronous timeout
contract (§7.1).

## 8. ScreenError

Each `ScreenError` occurrence carries own String slots `operation` and `kind`.
`operation` names the public operation that failed. `kind` is exactly one of:

```text
noTerminal
unsupported
busy
render
input
restore
```

Invalid public argument domains signal ordinary `Error`, never `ScreenError`.
For `textWidth`, availability precedes argument validation; measurement-specific
`ScreenError` occurrences use operation `"textWidth"` and only the existing
`"render"` and `"restore"` kinds as specified in §4.4.
Operations that require an open Screen after its close cutover signal a fresh
`IOLifecycleError` (`IO_CORE.md` §8).

## 9. Close

A Screen is Closable under `IO_CORE.md` §8; this section adds only its
resource-specific behavior.

Each `close()` invocation answers a fresh standard Future. The first admitted
invocation establishes the irreversible close cutover before it answers. After
the cutover, `size`, `clear`, `put`, `textWidth`, `present` and `nextEvent` signal
`IOLifecycleError`.

Close restores the terminal, including mouse reporting and relevant input
configuration changes made by the Screen, and releases every Screen resource
exactly once. Restoration covers the mouse reporting profile explicitly
selected at acquisition: for `mouse: "drag"`, button-motion reporting is
deactivated, once, whenever its activation was attempted, before the remaining
mouse reporting and terminal restoration, and a failure to deactivate it never
prevents those remaining restoration and release steps. An uncertain
button-motion deactivation is a terminal-restoration failure (below).

For a managed Screen (§4.5), normal cursor visibility is requested, once,
before curses mode ends (also after a failed acquisition that attempted any
visibility change), and, only when a native shape change was attempted,
the recognized reset `ESC [ 2 SPACE q` is written, once, after curses mode ends
while the output stream is still owned. Restoration promises the declared
normal state, not a shape configured earlier by another application. A
refused or failed managed restoration is a terminal-restoration failure
(below). Legacy restoration is unchanged.

While a drag Screen is open, the backend keeps button-motion reporting
established across its presentations. If a presentation leaves that reporting
mode uncertain, `present` fails as specified in §4.3, and every later
`nextEvent` signals `ScreenError` with kind `"input"` until the Screen is
closed; no reporting profile is silently downgraded.
Native destruction is never retried. Every remaining safe cleanup step is
attempted even when an earlier step failed; the first failure is recorded.
A restoration or release failure is a `ScreenError` with kind `"restore"`,
unless an existing foreign failure category applies (§2.3).

Successful completion resolves to the receiver. Every later `close()` answers
a fresh Future observing the same logical outcome; a failed close observation
fails with the exact recorded Error identity within the same isolation domain.

A failed close also permanently retires the public Screen receiver; it is
never reopened or reused. Restoration of the terminal mode and retirement of
the native controlling-terminal resources are distinguished from the release
of auxiliary resources that do not hold the controlling terminal:

- when terminal restoration and controlling-terminal retirement are known to
  have completed, the Screen is no longer active and a later
  `openControlling()` may acquire a fresh Screen, even if the release of an
  auxiliary resource failed and the close failed for that reason;
- when terminal restoration or controlling-terminal retirement failed or
  remains uncertain, it is never reported as a successful release, and later
  `openControlling()` invocations may signal `ScreenError` with kind
  `"busy"`.

The same distinction applies to the cleanup of a failed acquisition (§2.6).
No recovery or retry of an uncertain native resource is promised.

Closing never closes the Process standard input or output.

Ordinary `ensure` is the deterministic cleanup mechanism. Garbage collection,
fatal process termination and forced termination (for example `SIGKILL`) do
not guarantee terminal restoration.

## 10. Initial supported backend

The initial supported backend is Linux x86-64 (LP64) with the system-provided
wide-character curses library, authorized by the host. The backend is not
bundled with Protos. Other platforms signal the existing foreign availability
failures or `ScreenError` kind `"unsupported"`.
