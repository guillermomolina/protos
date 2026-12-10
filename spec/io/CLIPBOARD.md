# Protos Wayland Clipboard v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-09

This document is the single normative owner of the ordinary Standard Library
MODULE `std:clipboard` (D287, residual public contract approved by the project
owner for I205). It defines explicit, synchronous exchange of UTF-8 text with
the CLIPBOARD selection of one seat of a Wayland compositor that exposes the
`ext_data_control_manager_v1` protocol extension, with cooperative service of
published text.

The module adds no Core type, no Prelude binding, no ambient authority and no
general clipboard, selection, drag-and-drop or Wayland facility. Native
libraries, symbols, layouts, foreign-function signatures and Wayland object
identifiers used by an implementation are not part of this contract and are
never observable.

---

## 1. Module surface

```protos
Clipboard: import("std:clipboard")
```

The MODULE exports exactly:

```protos
Clipboard.openWayland(socketPath, seatName, mode, maxBytes, timeoutMs)
```

A Clipboard answered by `openWayland` supports exactly:

```protos
clipboard.readText()
clipboard.writeText(text)
clipboard.poll()
clipboard.close()
```

No `clear`, `watch`, `hasText`, `formats`, `copy`, `paste`, PRIMARY selection,
MIME-type selection or other operation exists.

## 2. Import and authority

Importing the MODULE loads no native library, connects to nothing, consults no
environment variable, creates no native resource, Task, Actor or thread and
grants no authority. There is no singleton and no Process-wide or Actor-wide
connection: every Clipboard owns exactly one private connection and its own
state.

`openWayland` validates every argument (§3) before any native admission. It
then requires the native authority of `spec/semantics/FFI.md`: the caller must
be the Process's RootActor and the host must authorize the library alias
`libc`. With no active native provider, the library import follows ordinary
import resolution and signals `Error`. With an active provider and no grant
for `libc`, it signals `ForeignError` category `unauthorized-library`.
Other native admission failures retain their existing FFI categories;
none is translated into a Clipboard I/O category. A denied library
acquisition does not load that library.

## 3. Acquisition

`openWayland(socketPath, seatName, mode, maxBytes, timeoutMs)` admits exactly:

- `socketPath`: a String whose UTF-8 encoding has 1 to 107 octets and no NUL.
  It is the filesystem path of the compositor's listening socket. No
  environment variable (for example `WAYLAND_DISPLAY` or `XDG_RUNTIME_DIR`)
  is consulted and no other compositor is tried.
- `seatName`: a non-empty String naming the seat whose CLIPBOARD selection is
  used.
- `mode`: exactly `"read"`, `"write"` or `"readWrite"`. It fixes, for the
  lifetime of the Clipboard, whether `readText` and `writeText` are available.
- `maxBytes`: an exact Integer in `0..2147483647`, the largest admitted text
  in UTF-8 octets for both reading and writing.
- `timeoutMs`: an exact Integer in `1..2147483647`, in milliseconds, bounding
  acquisition and each `readText` and `writeText`.

There are no defaults. Any other argument signals a fresh `InvalidIOArgument`
before native admission. A wrong arity is the ordinary argument-count Error.

Acquisition connects to `socketPath`, discovers the compositor's globals,
selects the seat whose announced name equals `seatName` and binds version 1 of
`ext_data_control_manager_v1`. It answers a fresh Clipboard only when all of
them are available. A missing or refusing socket, a missing seat, a missing
or older extension, a protocol error, a disconnection or the expiry of
`timeoutMs` signals a fresh `IOError`; the partial acquisition retires its
resources under the custody rules of §8 before the Error propagates. No fallback protocol (in particular no
`zwlr_data_control_manager_v1`), XWayland, X11 or other backend is ever used.

## 4. Lifecycle, direction and Error categories

A Clipboard is *open* after acquisition. It becomes *closed* by `close()` and
*broken* when a failure left its connection unusable (a disconnection, a
protocol error, a transport failure, or an unexpected failure during an
operation). A broken Clipboard has retired its connection and registered
resources under §8 and cannot be used again.

Every operation first checks the lifecycle: `readText`, `writeText` and `poll`
on a closed or broken Clipboard signal a fresh `IOLifecycleError` without
touching any resource. `readText` on a Clipboard acquired with mode `"write"`,
and `writeText` on one acquired with mode `"read"`, signal a fresh
`IOLifecycleError`: that direction is permanently unavailable. Argument
admission follows these checks.

Failures signal fresh occurrences of the existing categories of
`IO_CORE.md`: `InvalidIOArgument` for a rejected argument, `IOLifecycleError`
for lifecycle and direction rejection, `EncodingError` for invalid UTF-8
content (§5) and `IOError` for Clipboard I/O failures. Existing native
admission and unexpected Errors retain their original category. A failure
that leaves the connection
usable (a timeout, an incompatible selection, an over-limit read, an
unconfirmed publication) keeps the Clipboard open; any other failure makes it
broken before the Error propagates. A failure that left the connection's
transport in an unknown state is never reported as a recoverable timeout. No
new Error prototype is added.

## 5. Reading

`readText()` answers the current CLIPBOARD text of the selected seat.

It first waits until the compositor has processed every earlier request of
this Clipboard, so the selection it reads is at least as recent as that
point. Then:

- With no selection, it answers `null`.
- With a selection that does not offer `text/plain;charset=utf-8`, it signals
  `IOError`. An incompatible selection is never reported as absence and no
  other MIME type is requested or converted.
- Otherwise it requests `text/plain;charset=utf-8` and reads the delivered
  octets until end of stream. More than `maxBytes` octets signal `IOError`:
  the text is rejected, never truncated. The octets are decoded as strict
  UTF-8; invalid UTF-8 signals `EncodingError` and is never replaced. The
  answer is exactly the decoded text: no Unicode normalization, newline
  removal or conversion is applied. An existing empty selection answers the
  empty String.

End of stream proves only the end of the octets actually delivered, not that
the selection owner intended to send a complete text.

The whole operation has one absolute deadline, `timeoutMs` after it starts;
receiving fragments or unrelated events never extends it, and a result
observed after it is not accepted. Expiry signals `IOError`. No precision
beyond operating-system scheduling is promised. While
it waits it serves this Clipboard's own publications (§7), so reading a
selection this Clipboard published completes. The PRIMARY selection is never
requested.

## 6. Writing

`writeText(text)` admits a String whose UTF-8 encoding has at most `maxBytes`
octets; anything else signals `InvalidIOArgument` before any request. It
publishes the complete encoded text as the CLIPBOARD selection from a fresh
selection source offering exactly `text/plain;charset=utf-8`, waits until the
compositor has processed the publication, and answers the receiver.

The operation has one absolute deadline, as for reading. Expiry, or a source the compositor
cancelled before the publication was processed, signals `IOError`: success
is never reported for an unconfirmed publication. Completion establishes only
that the compositor processed the publication; it guarantees neither that the
text stays the selection nor how long it persists.

A source is used for exactly one publication. A later publication of the same
Clipboard, or of any other client, replaces the selection; the compositor then
cancels the earlier source and only that source is released. A Clipboard
retains at most a small, implementation-bounded number of uncancelled sources;
beyond it `writeText` signals `IOError`.

## 7. Cooperative service

Published text is delivered to other clients only by this Clipboard's own
operations, from the Actor that calls them. No Task, Actor, thread, process,
signal handler or callback is created and nothing runs in the background.
Each compositor request for the text is served from the retained encoded
octets of that publication, repeatedly, including requests that arrive before
`writeText` returns; requests for any other MIME type are refused by closing
their descriptor.

A request whose receiver cannot be served without waiting for it is refused
conservatively: its descriptor is closed and nothing is written to it. The
publication remains available for later requests, and the refusal affects
neither the Clipboard nor its connection. Which receivers are admitted is an
implementation choice, not part of this contract; an implementation admits
at least the pipes that ordinary clients supply.

`poll()` performs a finite amount of available work and never waits for
another client: receiving and dispatching compositor events, releasing
cancelled sources and advancing pending transfers. It answers `null`. A
transfer to a receiver that cannot accept more data keeps its progress for a
later call instead of waiting for it. A receiver that abandons a transfer
ends only that transfer: the publication stays available for later requests.
An application that publishes text must call `poll()` (or another operation)
regularly for as long as the text should be served; while the application is
busy with other work, no progress is guaranteed. Transfers never change the
status flags of descriptors that other clients may share. No guarantee is
made about the latency of the operating system calls involved.

## 8. Close

`close()` retires the connection and all resources held by the Clipboard
(pending transfers, received descriptors and native memory) and answers the
receiver. Later calls answer the receiver without effect. Every registered
resource receives one retirement attempt, with no retry even if a destructor
fails. Cleanup continues through the remaining resources and never replaces
the primary Error. If cleanup failed and no earlier operation reported it,
the first `close()` signals `IOError` once.

The existing `spec/semantics/FFI.md` custody and release rules apply:
acquisitions not published because result conversion failed remain in
provider custody until session shutdown. If an exceptional native
acquisition leaves descriptor ownership indeterminate, the Clipboard does
not retry a potentially completed close; it records unconfirmed retirement.
Retirement is not a guarantee of successful native destruction.

Closing a Clipboard stops that Clipboard from serving its published text. An
external clipboard manager may already have retained the text. Neither
disappearance nor persistence is guaranteed. Closing a Clipboard does not
explicitly clear the selection and never clears a selection owned by another
client.

`close()` is synchronous. A Clipboard is not a `Closable` (`IO_CORE.md` §8):
it answers no Future, and none of its synchronous operations promises
asynchronous cancellation.

## 9. Actors and composition

A Clipboard is Actor-local state of the RootActor that acquired it. Its
native resources belong to that RootActor's native session; native
operations attempted from any other Actor are refused under the RootActor-only
native authority of `spec/semantics/FFI.md`.

A Clipboard is independent of `std:terminal/screen` and `std:ui`. An
application composes them explicitly, for example by calling `poll()` before
each bounded `screen.nextEvent(timeoutMs)` of its single event loop.

## 10. Scope limits

The supported platform is Linux x86-64 with a Wayland compositor exposing
`ext_data_control_manager_v1` version 1 and the named seat. Remote terminal
clipboards (for example terminal escape sequences), browser clipboards, X11,
macOS and Windows are outside this contract.
