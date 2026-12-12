# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/guillermomolina/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""Test-only Wayland harness for std:clipboard programs.

Shared by ``dist/test_external_foreign_providers.py`` (portable JVM launcher)
and ``dist/validate_native.py`` (extracted Native launcher). It is never used
by production Protos and is not a general Wayland implementation.

``run_protocol`` serves a private directory of listening AF_UNIX sockets, one
per scenario, from a scripted in-process compositor that speaks exactly the
wl_display, wl_registry, wl_callback, wl_seat and ext-data-control-v1
messages std:clipboard uses. Every worker thread is supervised: an
unexpected exception, a worker still alive after cleanup, a protocol
violation (an unknown object, a client identifier reused while live, a
request on a destroyed offer, a request for PRIMARY content,
``set_selection(null)``, a cancelled source never destroyed, wrong
published data, changed descriptor status flags, data written to a
non-pipe), a mandatory transmission that could not be sent, truncated
ancillary data, an incomplete message at disconnection or a mandatory stage
that never happened is a problem of the result, even when the program
printed its marker.

Interoperability with an isolated headless ``sway`` lives in
``dist/clipboard_tests/clipboard_wayland_compositor.py``; ``compositor_tools`` and
``run_compositor`` below delegate to it.
"""

from __future__ import annotations

import fcntl
import os
from pathlib import Path
import selectors
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
from typing import Callable

GRANTS = ("libc=libc.so.6",)
TEXT = "text/plain;charset=utf-8"
SERVER_ID = 0xFF000000
# The programs' shared 122880-octet text: thirty octets repeated 4096 times.
LARGE = ("Large ✓ text \U0001F30D0123456789\n" * 4096).encode("utf-8")
UNICODE = "Protos ✓ ünïcode \U0001F30D é\r\nsecond\tline\n\n".encode("utf-8")
EXTERNAL = "external ñ \U0001F30D\n"
SCENARIOS = ("unicode", "empty", "absent", "html", "invalid", "large", "fragmented",
             "disconnect", "noextension", "churn", "stall", "trickle", "publish",
             "slowsync", "cancelfirst", "malformed", "composition", "replacement")
# Mandatory evidence of each program, recorded by the scripted compositor.
PROTOCOL_STAGES = ("unicode-read", "empty-read", "absent-read", "invalid-recovered",
                   "large-recovered", "html-recovered", "fragmented-replaced", "disconnected",
                   "churn-distinct", "server-id-reused", "churn-complete",
                   "stall-timeout", "trickle-timeout", "malformed-frame-sent")
PUBLISH_STAGES = ("publication-1-verified", "publication-2-verified", "publication-3-verified",
                  "fd-before-event", "fd-with-header", "fd-inside-event", "fd-after-event",
                  "non-pipe-file", "non-pipe-socket", "flags-blocking", "flags-nonblocking",
                  "slowsync-timeout", "slowsync-recovered", "cancel-first", "cancel-first-recovered")
COMPOSITION_STAGES = ("screen-publication-served",)
REPLACEMENT_STAGES = ("replacement-during-read", "ack-read")
STEP_TIMEOUT = 20.0
# A bounded operation of the programs that must expire (timeoutMs 1000).
SHORT_TIMEOUT = 1.0
# An expiry earlier than this is premature (an immediate failure).
EARLIEST_EXPIRY = 0.5
# Scheduling margin over SHORT_TIMEOUT before a late expiry is a failure.
TIMEOUT_MARGIN = 4.0
CHURN_OFFERS = 300
# Retired compositor identifiers the harness keeps for reuse, at most.
FREE_ID_LIMIT = 8
# Synchronizations of one acquisition (globals, seat names, selection).
ACQUISITION_SYNCS = 3


class Result:
    def __init__(self) -> None:
        self.problems: list[str] = []
        self.stdout = b""
        self.stderr = b""
        self.returncode: int | None = None
        self.log: list[str] = []

    @property
    def ok(self) -> bool:
        return not self.problems

    def diagnostics(self) -> str:
        return (f"exit={self.returncode}\nproblems={self.problems}\n"
                f"--- harness\n" + "\n".join(self.log) + "\n"
                f"--- stdout\n{self.stdout.decode('utf-8', 'replace')}"
                f"--- stderr\n{self.stderr.decode('utf-8', 'replace')}")


class ScenarioFailure(Exception):
    """A verification step of a scenario failed."""


def _string(text: str) -> bytes:
    octets = text.encode("utf-8") + b"\0"
    return struct.pack("<I", len(octets)) + octets + b"\0" * (-len(octets) % 4)


def _word(value: int) -> bytes:
    return struct.pack("<I", value)


def _event(obj: int, opcode: int, payload: bytes = b"") -> bytes:
    return struct.pack("<II", obj, ((8 + len(payload)) << 16) | opcode) + payload


class _Reader:
    def __init__(self, body: bytes) -> None:
        self.body, self.position = body, 0

    def word(self) -> int:
        if self.position + 4 > len(self.body):
            raise ValueError("truncated argument")
        value = struct.unpack_from("<I", self.body, self.position)[0]
        self.position += 4
        return value

    def string(self) -> str:
        length = self.word()
        octets = self.body[self.position:self.position + length]
        if length == 0 or len(octets) != length or octets[-1:] != b"\0":
            raise ValueError("malformed string")
        self.position += length + (-length % 4)
        if self.position > len(self.body):
            raise ValueError("string padding beyond the message")
        return octets[:-1].decode("utf-8")


def _read_exactly(fd: int, deadline: float, limit: int | None = None,
                  observe: Callable[[], None] | None = None) -> bytes:
    """Reads a pipe to EOF, or exactly limit octets, before the deadline;
    observe() runs after every chunk."""
    data = bytearray()
    os.set_blocking(fd, False)
    while limit is None or len(data) < limit:
        if time.monotonic() > deadline:
            raise ScenarioFailure(f"transfer stalled after {len(data)} octets")
        try:
            chunk = os.read(fd, 65536 if limit is None else min(65536, limit - len(data)))
        except BlockingIOError:
            time.sleep(0.005)
            continue
        if not chunk:
            break
        data += chunk
        if observe is not None:
            observe()
    return bytes(data)


class _Connection:
    """One client connection of the scripted compositor."""

    def __init__(self, server: "_Compositor", scenario: str, sock: socket.socket) -> None:
        self.server, self.scenario, self.sock = server, scenario, sock
        self.lock = threading.Lock()
        self.objects: dict[int, str] = {1: "wl_display"}
        # Client identifiers currently live (bound, created and not destroyed).
        self.client_live: set[int] = set()
        # Live offers only: a destroyed offer leaves this inventory.
        self.offers: dict[int, dict] = {}
        self.free_server_ids: list[int] = []
        self.sources: dict[int, dict] = {}
        self.fds: list[int] = []
        self.next_server = SERVER_ID
        self.device = 0
        self.registry = 0
        self.seats: list[int] = []
        # Whole-message fragmentation (fragmented scenario) and the explicit
        # placement of the descriptor of the next fd-carrying transmission.
        self.fragment = scenario == "fragmented"
        self.fd_mode: str | None = None
        self.publications = 0
        self.reads = 0
        self.syncs = 0
        self.previous = 0
        self.pending_mimes: list[str] = []
        self.held_callback: tuple[int, float] | None = None
        self.accepted = time.monotonic()
        self.barrier_requested: float | None = None
        self.closed = False
        self.peer_gone = False
        self.expected_disconnect = False

    def violation(self, text: str) -> None:
        self.server.violation(f"{self.scenario}: {text}")

    def stage(self, name: str) -> None:
        self.server.stage(name)

    # ---- transmission

    def _send_all(self, data: bytes, fds: list[int]) -> None:
        """Sends every octet exactly once; descriptors ride the first successful send."""
        ancillary = [(socket.SOL_SOCKET, socket.SCM_RIGHTS, struct.pack(f"{len(fds)}i", *fds))] if fds else []
        view = memoryview(data)
        while view:
            sent = self.sock.sendmsg([view], ancillary)
            if sent <= 0:
                raise ScenarioFailure("sendmsg made no progress")
            ancillary = []
            view = view[sent:]

    def _transmit(self, data: bytes, fds: list[int]) -> None:
        mode = self.fd_mode if fds else None
        if not self.fragment and mode is None:
            self._send_all(data, fds)
            return
        # The descriptor travels before the event (with a preceding seat
        # event), with its header, or inside its body, as selected.
        if mode == "before":
            self._send_all(_event(self.seats[0], 0, _word(0)), fds)
            fds = []
        pieces = [data[index:index + 3] for index in range(0, len(data), 3)]
        attach = min(3, len(pieces) - 1) if mode == "inside" else 0
        for index, piece in enumerate(pieces):
            self._send_all(piece, fds if index == attach else [])
            time.sleep(0.0005)

    def send(self, *events: tuple, required: bool = True) -> bool:
        """Sends events (object, opcode, payload[, fds]) as one transmission.

        Answers whether it was sent. A required transmission that cannot be
        sent because the peer is gone fails the step; an optional one (an
        event the client may legitimately no longer wait for) is skipped.
        """
        data, fds = b"", []
        for event in events:
            obj, opcode, payload = event[:3]
            data += _event(obj, opcode, payload)
            fds += list(event[3]) if len(event) > 3 else []
        with self.lock:
            if not (self.closed or self.peer_gone):
                try:
                    self._transmit(data, fds)
                    return True
                except (BrokenPipeError, ConnectionResetError):
                    self.peer_gone = True
        if required:
            raise ScenarioFailure("a required transmission could not be sent: the client is gone")
        return False

    def send_raw(self, data: bytes, fds: list[int]) -> None:
        """One unfragmented required transmission of prepared octets."""
        with self.lock:
            if self.closed or self.peer_gone:
                raise ScenarioFailure("a required transmission could not be sent: the client is gone")
            self._send_all(data, fds)

    def new_offer_id(self, reuse: bool) -> int:
        if reuse:
            if not self.free_server_ids:
                raise ScenarioFailure("no retired compositor identifier to reuse")
            return self.free_server_ids.pop(0)
        offer = self.next_server
        self.next_server += 1
        return offer

    def announce(self, content: bytes | None, mimes: tuple[str, ...] = (TEXT,), primary: bool = False,
                 proxy: int | None = None, reuse: bool = False) -> int:
        """A new offer made the selection (or PRIMARY); content None and no
        proxy is absence. Answers the offer identifier (0 for absence)."""
        if content is None and proxy is None:
            self.send((self.device, 3 if primary else 1, _word(0)))
            return 0
        offer = self.new_offer_id(reuse)
        self.objects[offer] = "offer"
        self.offers[offer] = {"content": content, "primary": primary, "proxy": proxy, "reused": reuse}
        events = [(self.device, 0, _word(offer))]
        events += [(offer, 0, _string(mime)) for mime in mimes]
        events.append((self.device, 3 if primary else 1, _word(offer)))
        self.send(*events)
        return offer

    def request_from(self, source: int, mime: str = TEXT, target: int | None = None) -> int | None:
        """Sends source.send with a fresh pipe (or the given descriptor, whose
        custody passes here); answers the read end of the fresh pipe. Every
        local descriptor is closed on every path except the answered one."""
        read_end = None
        if target is None:
            read_end, target = os.pipe()
        try:
            self.send((source, 0, _string(mime), [target]))
        except BaseException:
            if read_end is not None:
                os.close(read_end)
            raise
        finally:
            os.close(target)
        return read_end

    # ---- requests

    def new_client_object(self, new: int, kind: str) -> None:
        if new in self.client_live or not 2 <= new < SERVER_ID:
            self.violation(f"client identifier {new} reused while live or out of range")
        self.client_live.add(new)
        self.objects[new] = kind

    def retire_client_object(self, obj: int, required: bool = True) -> None:
        self.client_live.discard(obj)
        self.objects.pop(obj, None)
        self.send((1, 1, _word(obj)), required=required)

    def handle(self, obj: int, opcode: int, body: bytes) -> None:
        kind = self.objects.get(obj)
        reader = _Reader(body)
        if kind is None:
            self.violation(f"request on unknown object {obj}")
            return
        if kind == "wl_display" and opcode == 0:
            callback = reader.word()
            self.new_client_object(callback, "callback")
            self.sync(callback)
        elif kind == "wl_display" and opcode == 1:
            registry = reader.word()
            self.registry = registry
            self.new_client_object(registry, "wl_registry")
            globals_ = [(1, "wl_seat", 7), (2, "wl_output", 4), (3, "wl_seat", 7)]
            if self.scenario != "noextension":
                globals_.append((4, "ext_data_control_manager_v1", 1))
            if self.scenario == "stall":
                globals_ = []
            self.send(*[(registry, 0, _word(name) + _string(interface) + _word(version))
                        for name, interface, version in globals_])
        elif kind == "wl_registry" and opcode == 0:
            name, interface, version, new = reader.word(), reader.string(), reader.word(), reader.word()
            self.new_client_object(new, interface)
            if interface == "wl_seat":
                self.seats.append(new)
                self.send((new, 0, _word(3)), (new, 1, _string("seat1" if name == 1 else "seat0")))
            elif interface != "ext_data_control_manager_v1" or version != 1:
                self.violation(f"bound {interface} version {version}")
        elif kind == "ext_data_control_manager_v1" and opcode == 0:
            self.new_client_object(reader.word(), "source")
        elif kind == "ext_data_control_manager_v1" and opcode == 1:
            self.device, seat = reader.word(), reader.word()
            self.new_client_object(self.device, "device")
            if self.objects.get(seat) != "wl_seat" or seat != self.seats[-1]:
                self.violation("device of the wrong seat")
            self.initial_selection()
        elif kind == "device" and opcode == 0:
            source = reader.word()
            if source == 0:
                self.violation("set_selection(null)")
            elif self.objects.get(source) != "source" or (
                    source in self.sources and not self.sources[source]["destroyed"]):
                self.violation("set_selection of an unknown or already used source")
            else:
                self.sources[source] = {"destroyed": False}
                self.publish(source)
        elif kind == "source" and opcode == 0:
            mime = reader.string()
            self.pending_mimes.append(mime)
            if mime != TEXT:
                self.violation(f"offered {mime}")
        elif kind == "source" and opcode == 1:
            if obj in self.sources:
                self.sources[obj]["destroyed"] = True
            self.retire_client_object(obj, required=False)
        elif kind == "offer" and opcode == 0:
            mime = reader.string()
            if not self.fds:
                self.violation("receive without a descriptor")
                return
            self.receive(obj, mime, self.fds.pop(0))
        elif kind == "offer" and opcode == 1:
            # The client forgets the offer; the harness keeps no record of it
            # and only a bounded number of identifiers for later reuse.
            self.offers.pop(obj, None)
            self.objects.pop(obj, None)
            if len(self.free_server_ids) < FREE_ID_LIMIT:
                self.free_server_ids.append(obj)
        else:
            self.violation(f"unexpected request {kind}.{opcode}")
        if reader.position != len(body):
            self.violation(f"trailing arguments in {kind}.{opcode}")

    def answer_sync(self, callback: int, required: bool = True) -> None:
        if self.send((callback, 0, _word(1)), required=required):
            self.retire_client_object(callback, required=required)

    def sync(self, callback: int) -> None:
        self.syncs += 1
        if self.scenario == "malformed" and self.syncs == ACQUISITION_SYNCS + 1:
            # The first read barrier, after successful acquisition.
            self.send_raw(struct.pack("<II", callback, 4 << 16), [])
            self.stage("malformed-frame-sent")
            return
        if self.scenario == "stall":
            # Never completes the barrier; valid unrelated events keep arriving.
            self.barrier_requested = time.monotonic()
            self.server.spawn(f"{self.scenario} trickle", self.stall)
            return
        if self.scenario == "slowsync" and self.publications == 1 and self.held_callback is None:
            # The first publication's barrier is held until the client has
            # abandoned it and started the next publication.
            self.held_callback = (callback, time.monotonic())
            return
        if self.scenario == "slowsync" and self.held_callback is not None and self.publications == 2:
            held, since = self.held_callback
            self.held_callback = None
            elapsed = time.monotonic() - since
            if not EARLIEST_EXPIRY <= elapsed <= SHORT_TIMEOUT + TIMEOUT_MARGIN:
                self.violation(f"unexpected publication expiry after {elapsed:.2f}s")
            # The late confirmation of the first barrier precedes the second.
            self.answer_sync(held)
            self.answer_sync(callback)
            self.stage("slowsync-recovered")
            # The confirmed publication is offered back, so its content is read.
            self.announce(None, proxy=self.previous)
            return
        if self.scenario == "html" and self.syncs == ACQUISITION_SYNCS + 2:
            # The first read observed the incompatible offer.
            # Replace it before confirming the second read.
            self.announce(b"after-html")
        self.answer_sync(callback)

    def stall(self) -> None:
        for name in range(100, 200):
            if not self.send((self.registry, 0, _word(name) + _string("wl_output") + _word(4)),
                             required=False):
                break
            time.sleep(0.1)

    def initial_selection(self) -> None:
        contents = {"unicode": UNICODE, "empty": b"", "html": b"<b>x</b>", "invalid": b"\xff\xfe",
                    "large": LARGE, "fragmented": b"first", "disconnect": b"lost",
                    "publish": b"pending", "trickle": b"never complete", "churn": b"churn",
                    "replacement": EXTERNAL.encode("utf-8")}
        if self.scenario in ("unicode", "fragmented"):
            self.announce(b"never requested", primary=True)
        if self.scenario == "absent":
            self.announce(None)
            self.stage("absent-read")
        elif self.scenario in ("malformed", "composition"):
            self.announce(None)
        elif self.scenario == "html":
            self.announce(contents["html"], mimes=("text/html",))
        elif self.scenario in contents:
            self.announce(contents[self.scenario])

    def write_content(self, fd: int, content: bytes, abandon_allowed: bool) -> None:
        def write() -> None:
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(content)
            except BrokenPipeError:
                if not abandon_allowed:
                    raise
        try:
            self.server.spawn(f"{self.scenario} transfer", write)
        except BaseException:
            os.close(fd)
            raise

    def receive(self, offer: int, mime: str, fd: int) -> None:
        record = self.offers.get(offer)
        if record is None:
            self.violation("receive on a destroyed offer")
            os.close(fd)
            return
        if record["primary"]:
            self.violation("PRIMARY content requested")
        if mime != TEXT:
            self.violation(f"requested {mime}")
        self.reads += 1
        if self.scenario == "disconnect":
            # The compositor connection goes first; the transfer pipe's EOF
            # follows only after the client could observe the disconnection.
            self.expected_disconnect = True
            self.shutdown()
            time.sleep(0.3)
            os.close(fd)
            self.stage("disconnected")
            return
        if self.scenario == "replacement":
            if record["proxy"] is not None:
                # The old transfer reaches EOF without content while its
                # owner is replaced. The new acknowledgement is readable.
                try:
                    self.announce(b"ack-1")
                    self.send((record["proxy"], 1, b""))
                    self.stage("replacement-during-read")
                finally:
                    os.close(fd)
                return
            if record["content"] == b"ack-1":
                self.stage("ack-read")
        if record["proxy"] is not None:
            # The program's own publication, served back to it.
            try:
                self.send((record["proxy"], 0, _string(mime), [fd]))
            finally:
                os.close(fd)
            return
        if self.scenario == "trickle" and self.reads == 1:
            self.server.spawn("trickle writer", lambda: self.trickle(fd))
            self.announce(b"recovered")
            return
        # Over-limit readers abandon their transfer deliberately.
        self.write_content(fd, record["content"] or b"", self.scenario in ("large", "unicode"))
        if record["reused"]:
            self.stage("server-id-reused")
        if self.scenario == "unicode":
            self.stage("unicode-read")
        elif self.scenario == "empty":
            self.stage("empty-read")
        elif self.scenario == "invalid":
            if self.reads == 1:
                self.announce(b"valid-after-invalid")
            else:
                self.stage("invalid-recovered")
        elif self.scenario == "large":
            if self.reads == 1:
                self.announce(b"after-large")
            elif record["content"] == b"after-large":
                self.stage("large-recovered")
        elif self.scenario == "html":
            if record["content"] == b"after-html":
                self.stage("html-recovered")
        elif self.scenario == "fragmented":
            if self.reads == 1:
                self.announce(b"second")
            elif self.reads == 2:
                self.announce(b"also never requested", primary=True)
                self.stage("fragmented-replaced")
        elif self.scenario == "churn":
            self.churn(record)

    def churn(self, record: dict) -> None:
        """Phase one: CHURN_OFFERS successive offers with distinct identifiers
        and few live offers; phase two: a selection on a reused identifier."""
        if len(self.offers) > 3:
            self.violation(f"{len(self.offers)} offers live at once: replaced offers not destroyed")
        if self.reads < CHURN_OFFERS:
            self.announce(b"churn")
        elif self.reads == CHURN_OFFERS:
            distinct = self.next_server - SERVER_ID
            if distinct <= 256:
                raise ScenarioFailure(f"only {distinct} distinct offer identifiers")
            self.stage("churn-distinct")
            self.announce(b"churned")
        elif self.reads == CHURN_OFFERS + 1:
            self.announce(b"reused", reuse=True)
        elif self.reads == CHURN_OFFERS + 3 and record["reused"]:
            # A second read of the reused offer: the Clipboard continues.
            self.stage("churn-complete")

    def trickle(self, fd: int) -> None:
        """Fragments that never finish: the reader's deadline must not move."""
        started = time.monotonic()
        try:
            for _ in range(200):
                os.write(fd, b"x")
                time.sleep(0.1)
            raise ScenarioFailure("the reader never abandoned the trickle")
        except BrokenPipeError:
            elapsed = time.monotonic() - started
            if not EARLIEST_EXPIRY <= elapsed <= SHORT_TIMEOUT + TIMEOUT_MARGIN:
                raise ScenarioFailure(f"read expired after {elapsed:.2f}s")
            self.stage("trickle-timeout")
        finally:
            os.close(fd)

    # ---- publication verification

    def publish(self, source: int) -> None:
        self.publications += 1
        number = self.publications
        mimes, self.pending_mimes = self.pending_mimes, []
        if mimes != [TEXT]:
            self.violation(f"source offered {mimes}")
        if self.scenario == "replacement":
            if number != 1:
                self.violation("unexpected replacement-probe publication")
                return
            self.announce(None, proxy=source)
            return
        if self.scenario == "cancelfirst":
            if number == 1:
                # Cancelled before the barrier: never confirmed.
                self.send((source, 1, b""))
                record = self.sources[source]
                self.server.spawn("cancel-first destroy", lambda: self.await_destroyed(
                    record, "cancel-first"))
            else:
                self.stage("cancel-first-recovered")
                # Offered back before the barrier completes, so its content is read.
                self.announce(None, proxy=source)
            return
        if self.scenario == "slowsync":
            if number == 2:
                if self.held_callback is None:
                    self.violation("second publication without a held first confirmation")
                else:
                    # The client abandoned the first wait and started this one.
                    self.stage("slowsync-timeout")
                self.send((self.previous, 1, b""))
            self.previous = source
            return
        if self.scenario == "composition":
            if number != 1:
                self.violation("unexpected additional Screen publication")
            self.previous = source
            # Request data only after the physical ready marker, which
            # follows writeText returning.
            return
        if self.scenario != "publish":
            self.violation("unexpected publication")
            return
        self.announce(b"pending")
        expected = {1: LARGE, 2: b"second", 3: b""}.get(number)
        early = self.request_from(source) if number == 1 else None
        previous = None
        if number > 1:
            # Replacement cancels exactly the previous source.
            previous = self.sources[self.previous]
            self.send((self.previous, 1, b""))
        self.previous = source

        def verify() -> None:
            # checks() reads early without closing it; it is closed once here.
            try:
                self.verify(number, source, expected, early, previous)
            finally:
                if early is not None:
                    os.close(early)
        self.server.spawn(f"publication {number}", verify)

    def await_destroyed(self, record: dict, stage: str) -> None:
        deadline = time.monotonic() + STEP_TIMEOUT
        while not record["destroyed"]:
            if time.monotonic() > deadline:
                raise ScenarioFailure("cancelled source never destroyed")
            time.sleep(0.01)
        self.stage(stage)

    def verify(self, number: int, source: int, expected: bytes | None, early: int | None,
               previous: dict | None) -> None:
        try:
            self.checks(number, source, expected, early, previous)
        except ScenarioFailure as failure:
            self.announce(("failed: " + str(failure)).encode("utf-8"))
            raise
        self.stage(f"publication-{number}-verified")
        if number == 1:
            self.announce(None, proxy=source)
        else:
            self.announce(b"verified" if number == 2 else b"verified-empty")

    def collect(self, fd: int, limit: int | None = None,
                observe: Callable[[], None] | None = None) -> bytes:
        try:
            return _read_exactly(fd, time.monotonic() + STEP_TIMEOUT, limit, observe)
        finally:
            os.close(fd)

    def checks(self, number: int, source: int, expected: bytes | None, early: int | None,
               previous: dict | None) -> None:
        def require(condition: bool, text: str) -> None:
            if not condition:
                raise ScenarioFailure(text)

        require(expected is not None, "unexpected publication")
        if number != 1:
            require(self.collect(self.request_from(source)) == expected, "replacement data")
            self.await_destroyed(previous, f"publication-{number}-previous-destroyed")
            return
        require(_read_exactly(early, time.monotonic() + STEP_TIMEOUT) == expected,
                "request before the barrier")
        for _ in range(2):
            require(self.collect(self.request_from(source)) == expected, "repeated request")
        # Two requests, two descriptors, one transmission.
        ends = [os.pipe(), os.pipe()]
        try:
            try:
                self.send(*[(source, 0, _string(TEXT), [write]) for _, write in ends])
            finally:
                for _, write in ends:
                    os.close(write)
            results = [_read_exactly(read, time.monotonic() + STEP_TIMEOUT) for read, _ in ends]
        finally:
            for read, _ in ends:
                os.close(read)
        require(results == [expected, expected], "concurrent requests")
        # Back-pressure exceeding the pipe capacity, with the receiver's status
        # flags observed through a retained duplicate of the delivered end.
        for blocking in (True, False):
            self.check_flags(source, expected, blocking)
        # An abandoning receiver (the publisher sees EPIPE/SIGPIPE).
        self.collect(self.request_from(source), 100)
        require(self.collect(self.request_from(source, "text/html")) == b"",
                "unsupported MIME type was served")
        require(self.collect(self.request_from(source)) == expected, "request after an abandoned transfer")
        self.check_non_pipes(source)
        require(self.collect(self.request_from(source)) == expected, "request after non-pipe receivers")
        # Fragmented events with the descriptor explicitly before, with and
        # inside the event that consumes it.
        for mode, stage in (("before", "fd-before-event"), ("header", "fd-with-header"),
                            ("inside", "fd-inside-event")):
            self.fd_mode = mode
            try:
                read_end = self.request_from(source)
            finally:
                self.fd_mode = None
            require(self.collect(read_end) == expected, f"descriptor {mode} its event")
            self.stage(stage)
        self.check_descriptor_after_event(source, expected)

    def check_flags(self, source: int, expected: bytes, blocking: bool) -> None:
        name = "flags-blocking" if blocking else "flags-nonblocking"
        read_end, write_end = os.pipe()
        retained = None
        try:
            os.set_blocking(write_end, blocking)
            retained = os.dup(write_end)
            original = fcntl.fcntl(retained, fcntl.F_GETFL)

            def unchanged() -> None:
                if fcntl.fcntl(retained, fcntl.F_GETFL) != original:
                    raise ScenarioFailure(f"{name}: status flags changed during the transfer")
            target, write_end = write_end, None
            self.request_from(source, target=target)
            time.sleep(0.5)
            unchanged()
            # Progressive draining, observing the flags after every chunk.
            data = _read_exactly(read_end, time.monotonic() + STEP_TIMEOUT, len(expected), unchanged)
            if data != expected:
                raise ScenarioFailure(f"{name}: data")
            unchanged()
            os.close(retained)
            retained = None
            if _read_exactly(read_end, time.monotonic() + STEP_TIMEOUT) != b"":
                raise ScenarioFailure(f"{name}: data beyond the publication")
        finally:
            for fd in (retained, write_end, read_end):
                if fd is not None:
                    os.close(fd)
        self.stage(name)

    def check_non_pipes(self, source: int) -> None:
        with tempfile.TemporaryFile() as regular:
            regular.write(b"original")
            regular.flush()
            self.request_from(source, target=os.dup(regular.fileno()))
            # A valid request afterwards proves the earlier one was processed.
            self.collect(self.request_from(source))
            regular.seek(0)
            if regular.read() != b"original":
                raise ScenarioFailure("a regular file received data")
        self.stage("non-pipe-file")
        local, delivered = socket.socketpair()
        try:
            self.request_from(source, target=delivered.detach())
            local.settimeout(STEP_TIMEOUT)
            if local.recv(16) != b"":
                raise ScenarioFailure("a socket received data")
        finally:
            delivered.close()
            local.close()
        self.stage("non-pipe-socket")

    def check_descriptor_after_event(self, source: int, expected: bytes) -> None:
        """All octets of source.send without ancillary data; the descriptor
        follows 300 ms later with another valid event, in a separate
        transmission."""
        read_end, write_end = os.pipe()
        try:
            try:
                self.send_raw(_event(source, 0, _string(TEXT)), [])
                time.sleep(0.3)
                self.send_raw(_event(self.seats[0], 0, _word(3)), [write_end])
            finally:
                os.close(write_end)
            data = _read_exactly(read_end, time.monotonic() + STEP_TIMEOUT)
        finally:
            os.close(read_end)
        if data != expected:
            raise ScenarioFailure("descriptor after its event")
        self.stage("fd-after-event")

    # ---- transport

    def shutdown(self) -> None:
        with self.lock:
            if not self.closed:
                self.closed = True
                try:
                    self.sock.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass  # The peer already disconnected; nothing remains to stop.

    def serve(self) -> None:
        buffer = b""
        selector = selectors.DefaultSelector()
        selector.register(self.sock, selectors.EVENT_READ)
        try:
            while not self.closed:
                if not selector.select(0.1):
                    if self.server.forced.is_set():
                        break
                    continue
                try:
                    data, ancillary, flags, _ = self.sock.recvmsg(4096, socket.CMSG_SPACE(28 * 4))
                except ConnectionResetError:
                    data, ancillary, flags = b"", [], 0
                if flags & socket.MSG_CTRUNC:
                    self.violation("truncated ancillary data")
                for level, kind, payload in ancillary:
                    if level == socket.SOL_SOCKET and kind == socket.SCM_RIGHTS:
                        count = len(payload) // 4
                        self.fds += list(struct.unpack(f"{count}i", payload[:count * 4]))
                    else:
                        self.violation(f"unexpected ancillary data {level}/{kind}")
                if not data:
                    break
                buffer += data
                while len(buffer) >= 8:
                    obj, word = struct.unpack_from("<II", buffer)
                    size = word >> 16
                    if size < 8 or size % 4:
                        self.violation(f"malformed request size {size}")
                        return
                    if len(buffer) < size:
                        break
                    try:
                        self.handle(obj, word & 0xFFFF, buffer[8:size])
                    except (ValueError, UnicodeDecodeError, struct.error) as error:
                        self.violation(f"parse error: {error}")
                    buffer = buffer[size:]
            if buffer and not self.expected_disconnect:
                self.violation(f"{len(buffer)} octets of an incomplete or unprocessed request remain")
            if self.scenario == "stall":
                self.check_stall()
        finally:
            selector.close()
            with self.lock:
                self.closed = True
                for fd in self.fds:
                    os.close(fd)
                self.fds = []
                self.sock.close()
            if self.scenario == "publish" and self.publications != 3:
                self.violation(f"{self.publications} publications instead of 3")

    def check_stall(self) -> None:
        """The acquisition expired while it waited for the barrier."""
        if self.barrier_requested is None:
            self.violation("the client disconnected before requesting the barrier")
            return
        elapsed = time.monotonic() - self.accepted
        if not EARLIEST_EXPIRY <= elapsed <= SHORT_TIMEOUT + TIMEOUT_MARGIN:
            self.violation(f"acquisition expired after {elapsed:.2f}s")
        else:
            self.stage("stall-timeout")


class _Compositor:
    def __init__(self, directory: Path) -> None:
        self.directory = directory
        self.violations: list[str] = []
        self.stages: set[str] = set()
        self.lock = threading.Lock()
        self.accepting_stopped = threading.Event()
        self.forced = threading.Event()
        self.listeners: list[socket.socket] = []
        self.connections: list[_Connection] = []
        self.threads: list[threading.Thread] = []
        self.acceptors: list[threading.Thread] = []

    def violation(self, text: str) -> None:
        with self.lock:
            self.violations.append(text)

    def stage(self, name: str) -> None:
        with self.lock:
            self.stages.add(name)

    def spawn(self, name: str, target: Callable[[], object], acceptor: bool = False) -> None:
        """A supervised worker: every unexpected exception becomes a violation.
        It is started and registered under one lock, so stop() never
        observes a thread that was not started."""
        def run() -> None:
            try:
                target()
            except BaseException as error:  # Every failure must reach the result.
                self.violation(f"{name}: {type(error).__name__}: {error}")
        thread = threading.Thread(target=run, name=name, daemon=True)
        with self.lock:
            thread.start()
            (self.acceptors if acceptor else self.threads).append(thread)

    def start(self) -> None:
        for scenario in SCENARIOS:
            listener = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
            listener.bind(str(self.directory / scenario))
            listener.listen(16)
            listener.settimeout(0.1)
            self.listeners.append(listener)
            self.spawn(f"accept {scenario}", lambda scenario=scenario, listener=listener:
                       self.accept(scenario, listener), acceptor=True)

    def accept(self, scenario: str, listener: socket.socket) -> None:
        while not self.accepting_stopped.is_set():
            try:
                sock, _ = listener.accept()
            except socket.timeout:
                continue
            sock.settimeout(STEP_TIMEOUT)
            connection = _Connection(self, scenario, sock)
            with self.lock:
                if self.accepting_stopped.is_set():
                    sock.close()
                    return
                self.connections.append(connection)
            self.spawn(f"serve {scenario}", connection.serve)

    def _join(self, threads: list[threading.Thread], deadline: float) -> None:
        for thread in threads:
            thread.join(max(0.0, deadline - time.monotonic()))

    def stop(self, graceful: bool) -> None:
        """Stops accepting. After a normal program exit every connection may
        first process its remaining requests until EOF and every worker may
        finish, within a bounded time; then whatever remains is closed by
        force. A worker still alive at the end is a problem."""
        self.accepting_stopped.set()
        with self.lock:
            acceptors = list(self.acceptors)
        self._join(acceptors, time.monotonic() + STEP_TIMEOUT)
        if graceful:
            deadline = time.monotonic() + STEP_TIMEOUT
            while time.monotonic() < deadline:
                with self.lock:
                    threads = list(self.threads)
                if not any(thread.is_alive() for thread in threads):
                    break
                self._join(threads, min(deadline, time.monotonic() + 0.1))
        self.forced.set()
        with self.lock:
            connections = list(self.connections)
        for connection in connections:
            if not connection.closed:
                if graceful:
                    self.violation(f"{connection.scenario}: connection still open after the program ended")
                connection.shutdown()
        deadline = time.monotonic() + STEP_TIMEOUT
        with self.lock:
            threads = list(self.threads)
        self._join(threads, deadline)
        for listener in self.listeners:
            listener.close()
        alive = [thread.name for thread in threads + acceptors if thread.is_alive()]
        if alive:
            self.violation(f"workers still alive after cleanup: {alive}")


def grant_options() -> list[str]:
    options: list[str] = []
    for grant in GRANTS:
        options += ["--allow-library", grant]
    return options


def isolated(env: dict[str, str]) -> dict[str, str]:
    """A child environment without any reference to the user's desktop session."""
    return {key: value for key, value in env.items()
            if key not in ("WAYLAND_DISPLAY", "WAYLAND_SOCKET", "DISPLAY", "SWAYSOCK")}


def finish(result: Result, returncode: int, stdout: bytes, stderr: bytes, marker: str) -> None:
    result.returncode = returncode
    result.stdout, result.stderr = stdout, stderr
    if returncode != 0:
        result.problems.append(f"exit {returncode}")
    if stdout != (marker + "\n").encode("utf-8"):
        result.problems.append(f"stdout {stdout!r}")
    if stderr:
        result.problems.append("unexpected stderr")


def run_protocol(launcher: list[str], program: Path, marker: str, stages: tuple[str, ...],
                 cwd: Path, env: dict[str, str], timeout: float = 600,
                 *, with_screen: bool = False,
                 socket_scenario: str | None = None,
                 program_args: tuple[str, ...] = ()) -> Result:
    """Run one program against the scripted compositor of a private directory."""
    result = Result()
    directory = Path(tempfile.mkdtemp(prefix="protos-clipboard-"))
    server = _Compositor(directory)
    graceful = False
    try:
        server.start()
        if with_screen:
            import terminal_screen_pty

            def request_after_presentation() -> None:
                with server.lock:
                    connections = [c for c in server.connections
                                   if c.scenario == "composition"]
                if len(connections) != 1 or not connections[0].previous:
                    raise ScenarioFailure("expected one published Screen selection")
                connection = connections[0]
                data = connection.collect(connection.request_from(connection.previous))
                if data != b"cooperative screen text":
                    raise ScenarioFailure("wrong text served during the Screen event loop")
                server.stage("screen-publication-served")

            terminal = terminal_screen_pty.run_clipboard(
                launcher, program, directory, cwd, isolated(env),
                request_after_presentation, marker, timeout)
            finish(result, terminal.returncode, terminal.stdout, terminal.stderr, marker)
            result.problems.extend(terminal.problems)
            result.log.append(terminal.diagnostics())
            graceful = terminal.returncode == 0
        else:
            try:
                argument = directory if socket_scenario is None else directory / socket_scenario
                completed = subprocess.run(
                    [*launcher, *grant_options(), str(program), str(argument), *program_args],
                    cwd=cwd, env=isolated(env), stdin=subprocess.DEVNULL,
                                           capture_output=True, timeout=timeout)
                finish(result, completed.returncode, completed.stdout, completed.stderr, marker)
                graceful = True
            except subprocess.TimeoutExpired as expired:
                result.problems.append(f"timed out after {timeout}s")
                result.stdout, result.stderr = expired.stdout or b"", expired.stderr or b""
    finally:
        server.stop(graceful)
        shutil.rmtree(directory, ignore_errors=True)
    result.problems += server.violations
    missing = sorted(set(stages) - server.stages)
    if missing:
        result.problems.append(f"mandatory stages never reached: {missing}")
    result.log.append(f"stages: {sorted(server.stages)}")
    return result


def compositor_tools() -> list[str]:
    """The external tools the real-compositor case needs that are missing."""
    from . import clipboard_wayland_compositor
    return clipboard_wayland_compositor.compositor_tools()


def run_compositor(launcher: list[str], program: Path, marker: str, cwd: Path, env: dict[str, str],
                   timeout: float = 600) -> Result:
    """Require the scripted replacement regression and real interoperability."""
    from . import clipboard_wayland_compositor

    regression = run_protocol(
        launcher, program, "CLIPBOARD-REPLACEMENT-PASS",
        REPLACEMENT_STAGES, cwd, env, timeout,
        socket_scenario="replacement",
        program_args=("replacement-probe",))
    if not regression.ok:
        regression.problems.insert(0, "scripted replacement regression failed")
        return regression

    result = clipboard_wayland_compositor.run_compositor(
        launcher, program, marker, cwd, env, timeout)
    result.log.insert(0, "scripted replacement regression: PASS\n" + regression.diagnostics())
    return result
