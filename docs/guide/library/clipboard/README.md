# Wayland clipboard: `std:clipboard`

Use `std:clipboard` to read and publish plain text on the CLIPBOARD selection
of a Wayland desktop: the clipboard behind the usual copy and paste.

The normative authority is [CLIPBOARD.md](../../../../spec/io/CLIPBOARD.md).
This guide explains the Standard Library contract; it adds no Core type and no
Prelude binding.

```protos
Clipboard: import("std:clipboard")
clipboard: Clipboard.openWayland(socketPath, "seat0", "readWrite", 65536, 2000)
(() => {
    text: clipboard.readText()          // a String, or null without a selection
    clipboard.writeText("Hello ✓\n")    // published once the compositor processed it
    while(stillRunning()) {
        clipboard.poll()                // serve the published text
        doOtherWork()
    }
}).ensure(() => clipboard.close())
```

Complete programs: [clipboard](../../../../protos/examples/clipboard/clipboard.protos),
[terminal clipboard](../../../../protos/examples/clipboard/terminal-clipboard.protos)
and the tutorial lesson
[06-clipboard](../../../../protos/tutorials/19-terminal-and-ui/06-clipboard.protos).

## Authority and acquisition

Importing `std:clipboard` loads nothing, connects to nothing, reads no
environment variable and needs no grant. Only `openWayland` acquires anything,
and it needs:

- the RootActor, and
- the host grant of the C library: `--allow-library libc=libc.so.6` (on the
  portable JVM also the FFM provider JAR, see the
  [FFM provider guide](../../interop/ffm-provider.md)).

Every choice is an explicit argument:

| Argument | Meaning |
|---|---|
| `socketPath` | The compositor's socket path (1–107 UTF-8 octets). Usually `$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY`, but your program decides; Protos never reads those variables. |
| `seatName` | The seat whose clipboard you use, for example `"seat0"`. |
| `mode` | `"read"`, `"write"` or `"readWrite"`; the other direction is unavailable for the Clipboard's whole life. |
| `maxBytes` | The largest text read or written, in UTF-8 octets (0–2147483647). |
| `timeoutMs` | The longest wait of acquisition and of each `readText()`/`writeText()` (1–2147483647 ms). |

An invalid argument signals `InvalidIOArgument`. Without an active native
provider, library resolution signals `Error`; an active provider without
the libc grant signals `ForeignError` (`unauthorized-library`). A missing
socket, seat or protocol support signals `IOError`, with cleanup under the
existing FFI custody rules. Each successful call answers
an independent Clipboard with its own connection; there is no shared global
clipboard object.

## Reading

`readText()` answers:

- `null` when there is no selection at all;
- `""` when the selection is an empty text;
- otherwise the exact text, with its newlines and without any Unicode
  normalization.

A selection that offers no UTF-8 text (for example only an image) signals
`IOError`; it is not reported as "no selection". A text over `maxBytes` is
rejected with `IOError`, never truncated, and invalid UTF-8 signals
`EncodingError`. The Clipboard stays usable after these errors.

## Publishing and `poll()`

`writeText(text)` publishes the complete text and returns the Clipboard once
the compositor has processed it. A text over `maxBytes` signals
`InvalidIOArgument`; an unconfirmed publication signals `IOError`.

Publishing does not copy the text into the compositor. Other applications ask
your program for it each time they paste, and your program answers only while
it calls `poll()` (or another Clipboard operation). Nothing runs in the
background: no thread, Task or helper process. Call `poll()` regularly for as
long as the text should be pasteable; while your program is busy elsewhere,
pastes wait. `poll()` never waits for another application and answers `null`.

Each paste request is answered only when the pasting application supplied an
ordinary pipe; any other request is refused without data and the text stays
available for the next paste. An application that stops reading in the middle
of a paste ends only that paste.

In an interactive terminal program, serve the Clipboard from the one event
loop and give the Screen a finite timeout:

```protos
while(!done) {
    clipboard.poll()
    event: screen.nextEvent(100)
    ...
}
```

The Clipboard knows nothing about Screens or widgets; you compose them.

## Closing and persistence

`close()` retires the connection and registered resources once and returns
the Clipboard; calling it again does nothing. An unreported cleanup failure
signals `IOError` once, without retrying a native destructor. Acquisitions
retained by the provider follow the existing FFI session custody rules.
After `close()` or a fatal protocol/transport failure, the other operations
signal `IOLifecycleError`.

Closing a Clipboard stops that Clipboard from serving its published text. An
external clipboard manager may already have retained the text, so neither
disappearance nor persistence is guaranteed. Closing does not explicitly
clear the selection and never clears a selection owned by another
application.

## Which clipboard this is

`std:clipboard` talks to a Wayland compositor that exposes the
`ext_data_control_manager_v1` protocol (for example recent Sway). Compositors
without it are not supported, and no X11, XWayland or other fallback is tried.

It is the desktop clipboard of that compositor. It is not:

- the clipboard of a terminal you reach over SSH (terminal escape sequences
  such as OSC 52), nor
- a web browser's clipboard.

Only text (`text/plain;charset=utf-8`) on the CLIPBOARD selection is
supported; the PRIMARY (middle-click) selection is never read or written.
