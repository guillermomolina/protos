/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosValueLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I115: direct GetLen / BinarySubscript / SetItem over standard Bytes. */
final class ProtosI115BytesDirectOperationTest {
    private static final String SOURCE = "source: Encoding.UTF8.encode(\"jobs\")\n";

    @Test
    void unsignedOctetCarriersComposeAcrossLocalAndCapturedConsumers() {
        String setup = """
                source: Encoding.UTF8.encode("abcde")
                source[0] = 0
                source[1] = 127
                source[2] = 128
                source[3] = 254
                source[4] = 255
                receiver: { consume: (value) => { value } }
                consume: (value) => { value }
                read: (bytes, index) => {
                    result: receiver.consume(bytes[index])
                    result
                }
                captured: (index) => { result: consume(source[index]); result }
                """;
        assertEquals(764L, evalLong(setup + """
                total: 0
                for(i, 0, 5) { total = total + source[i] }
                total
                """));
        assertTrue(evalBoolean(setup + """
                expected: [0, 127, 128, 254, 255]
                ok: true
                rounds: 0
                while(rounds < 12) {
                    for(i, 0, 5) {
                        source[i]
                        ok = ok && (read(source, i) === expected[i])
                        ok = ok && (captured(i) === expected[i])
                        ok = ok && (source[i] + 1 == expected[i] + 1)
                        if((source[i] >= 128) && (source[i] <= 255)) {
                            ok = ok && (i >= 2)
                        } else {
                            ok = ok && (i < 2)
                        }
                    }
                    rounds = rounds + 1
                }
                marker: {}
                source.at: (index) => { marker }
                ok = ok && (read(source, 0) === marker) && (captured(0) === marker)
                source.removeSlot("at")
                ok && (read(source, 0) === 0) && (captured(4) === 255)
                """));
        for (String index : List.of("0 - 1", "5", "2147483648", "4294967296",
                "9223372036854775807")) {
            assertTrue(signals(setup + "read(source, " + index + ")"), index);
            assertTrue(signals(setup + "captured(" + index + ")"), index);
        }
    }

    @Test
    void nestedAndStagedByteCopyLoopsAgree() {
        assertTrue(evalBoolean("""
                source: Encoding.UTF8.encode("abcde")
                source[0] = 0
                source[1] = 127
                source[2] = 128
                source[3] = 254
                source[4] = 255
                factory: Encoding.UTF8.encode("").parent()
                nested: factory()
                staged: factory()
                for(i, 0, source.size()) { nested.add(source[i]) }
                for(i, 0, source.size()) {
                    octet: source[i]
                    staged.add(octet)
                }
                ok: (nested.size() == source.size()) && (staged.size() == source.size())
                for(i, 0, source.size()) {
                    ok = ok && (nested[i] === staged[i]) && (nested[i] === source[i])
                }
                nested[0] = 1
                ok && (source[0] === 0) && (staged[0] === 0)
                """));
    }

    @Test
    void bytesSizeIsDirectLength() {
        assertEquals(4L, evalLong(SOURCE + "source.size()"));
        assertTrue(evalBoolean(SOURCE + "source.size() == 4"));
    }

    @Test
    void bytesIndexedReadReturnsOctet() {
        assertEquals(106L, evalLong(SOURCE + "source[0]"));
        assertEquals(115L, evalLong(SOURCE + "source.at(3)"));
    }

    @Test
    void contextualIfObservesBytesSize() {
        assertEquals(1L, evalLong(SOURCE
                + "hit: 0\nif(source.size() == 4) { hit = 1 }\nhit"));
        assertEquals(0L, evalLong(SOURCE
                + "hit: 0\nif(source.size() == 0) { hit = 1 }\nhit"));
    }

    @Test
    void arrayLengthAndIndexingUnchanged() {
        assertEquals(3L, evalLong("a: [7, 8, 9]\na.size()"));
        assertEquals(8L, evalLong("a: [7, 8, 9]\na[1]"));
        assertTrue(signals("a: [7, 8, 9]\na[0 - 1]"));
        assertTrue(signals("a: [7, 8, 9]\na[3]"));
        assertTrue(signals("a: [7, 8, 9]\na[9223372036854775807]"));
    }

    @Test
    void invalidBytesIndexesSignalGuestError() {
        assertTrue(signals(SOURCE + "source[0 - 1]"));
        assertTrue(signals(SOURCE + "source[4]"));
        assertTrue(signals(SOURCE + "source[4294967296]"));
        assertTrue(signals(SOURCE + "source[9223372036854775807]"));
    }

    @Test
    void validBytesIndexedAssignment() {
        assertEquals(107L, evalLong(SOURCE
                + "source[0] = 107\nsource[0]"));
        assertEquals(4L, evalLong(SOURCE
                + "source[3] = 255\nsource.size()"));
    }

    @Test
    void invalidOctetsAndFrozenBytesSignalGuestError() {
        assertTrue(signals(SOURCE + "source[0] = 256"));
        assertTrue(signals(SOURCE + "source[0] = 0 - 1"));
        assertTrue(signals(SOURCE + "source[4] = 1"));
        assertTrue(signals(SOURCE + "source.freeze()\nsource[0] = 1"));
    }

    @Test
    void validAndInvalidIndexesThroughTheSameSites() {
        assertTrue(evalBoolean(SOURCE + """
                read: (b, i) => { b[i] }
                write: (b, i, v) => { b[i] = v }
                ok: true
                i: 0
                while(i < 10) {
                    ok = ok && (read(source, 0) == 106) && (write(source, 1, 120) == 120)
                    ok = ok && Error.handle(() => { read(source, 4); false }, (caught) => true)
                    ok = ok && Error.handle(() => { read(source, "x"); false }, (caught) => true)
                    ok = ok && Error.handle(() => { write(source, 0, 256); false }, (caught) => true)
                    ok = ok && Error.handle(() => { write(source, 9, 1); false }, (caught) => true)
                    i = i + 1
                }
                ok && (source[1] == 120) && (source[0] == 106)
                """));
    }

    @Test
    void frozenBytesRejectWritesBeforeIndexAndOctetChecks() {
        assertTrue(signals(SOURCE + "source.freeze()\nsource[9] = 1"));
        assertTrue(signals(SOURCE + "source.freeze()\nsource[0] = 300"));
        assertEquals(106L, evalLong(SOURCE + "source.freeze()\n"
                + "Error.handle(() => { source[0] = 1 }, (caught) => null)\nsource[0]"));
    }

    @Test
    void redefinedBytesProtocolIsSelectedAndRestored() {
        assertTrue(evalBoolean(SOURCE + """
                read: (b) => { b[0] }
                write: (b) => { b.atPut(1, 111) }
                length: (b) => { b.size() }
                standard: () => {
                    (read(source) == 106) && (write(source) == 111) && (length(source) == 4)
                }
                ok: standard()
                source.at: (index) => { 70 }
                source.atPut: (index, value) => { 71 }
                source.size: () => { 72 }
                ok = ok && (read(source) == 70) && (write(source) == 71) && (length(source) == 72)
                ok = ok && ((source[0] = 5) == 5)
                source.removeSlot("at")
                source.removeSlot("atPut")
                source.removeSlot("size")
                ok && standard()
                """));
    }

    /*
     * Warmed Bytes sites observe a redefinition of at, atPut and size through
     * the same selection as Array, and return to the standard behavior once
     * the redefinitions are removed; a redefined atPut writes nothing.
     *
     * This is a guest-semantics test only. Re-running the same sites before
     * and after the redefinition checks the observed results; it does not
     * demonstrate any physical specialization, quickening or compilation
     * tier. Those structural properties of BinarySubscript are checked by
     * the instruction-level tests in ProtosI115IndexedOperationTest.
     */
    @Test
    void warmedBytesSitesObserveRedefinitionAndRestoration() {
        assertTrue(evalBoolean(SOURCE + """
                read: (b, i) => { b[i] }
                write: (b, i, v) => { b[i] = v }
                put: (b, i, v) => { b.atPut(i, v) }
                length: (b) => { b.size() }
                ok: true
                k: 0
                while(k < 12) {
                    ok = ok && (read(source, 0) == 106) && (write(source, 1, 111) == 111)
                    ok = ok && (put(source, 2, 98) == 98) && (length(source) == 4)
                    k = k + 1
                }
                source.at: (index) => { 1 }
                source.atPut: (index, value) => { 2 }
                source.size: () => { 3 }
                k = 0
                while(k < 3) {
                    ok = ok && (read(source, 0) == 1) && (write(source, 1, 120) == 120)
                    ok = ok && (put(source, 1, 120) == 2) && (length(source) == 3)
                    k = k + 1
                }
                source.removeSlot("at")
                source.removeSlot("atPut")
                source.removeSlot("size")
                ok && (read(source, 1) == 111) && (length(source) == 4) && (write(source, 3, 115) == 115) && (read(source, 3) == 115)
                """));
    }

    /*
     * Bytes bounds over signed long indexes: 0..size-1 is accepted, every
     * negative index and every index at or above the size signals the
     * guest Error without normalization or truncation, and a handled Error
     * leaves the octets intact.
     */
    @Test
    void unsignedBytesBoundsPreserveLongIndexSemantics() {
        assertEquals(106L, evalLong(SOURCE + "source[0]"));
        assertEquals(115L, evalLong(SOURCE + "source[3]"));
        assertEquals(1L, evalLong(SOURCE + "source[0] = 1\nsource[0]"));
        assertEquals(255L, evalLong(SOURCE + "source[3] = 255\nsource[3]"));
        for (String index : List.of(
                "0 - 1",
                "0 - 9223372036854775807 - 1",
                "4",
                "5",
                "2147483648",
                "4294967296",
                "9223372036854775807")) {
            assertTrue(signals(SOURCE + "source[" + index + "]"), index);
            assertTrue(signals(SOURCE + "source[" + index + "] = 1"), index);
            assertTrue(evalBoolean(SOURCE
                    + "Error.handle(() => { source[" + index + "] }, (caught) => null)\n"
                    + "Error.handle(() => { source[" + index + "] = 7 }, (caught) => null)\n"
                    + "(source.size() == 4) && (source[0] == 106) && (source[1] == 111)"
                    + " && (source[2] == 98) && (source[3] == 115)"), index);
        }
    }

    /*
     * The unsigned bound applies only to the standard Bytes behavior: a
     * redefined at or atPut is still selected for an index the standard
     * behavior would reject, the standard bound returns once the
     * redefinitions are removed, FROZEN still precedes index and octet
     * checks, and indexed assignment still answers its right-hand side.
     */
    @Test
    void unsignedBytesBoundsPreserveSelectionAndFreeze() {
        assertTrue(evalBoolean(SOURCE + """
                read: (b, i) => { b[i] }
                write: (b, i, v) => { b[i] = v }
                put: (b, i, v) => { b.atPut(i, v) }
                failed: (f) => { Error.handle(() => { f(); false }, (caught) => true) }
                ok: true
                k: 0
                while(k < 12) {
                    ok = ok && (read(source, 0) == 106) && (write(source, 1, 111) == 111)
                    ok = ok && failed(() => { read(source, 4) }) && failed(() => { read(source, 0 - 1) })
                    ok = ok && failed(() => { write(source, 4294967296, 1) })
                    k = k + 1
                }
                source.at: (index) => { 1 }
                source.atPut: (index, value) => { 2 }
                ok = ok && (read(source, 4) == 1) && (read(source, 0 - 1) == 1)
                ok = ok && (read(source, 9223372036854775807) == 1)
                ok = ok && (put(source, 4294967296, 7) == 2) && (put(source, 0 - 1, 7) == 2)
                ok = ok && (write(source, 4, 120) == 120)
                source.removeSlot("at")
                source.removeSlot("atPut")
                ok = ok && failed(() => { read(source, 4) }) && failed(() => { write(source, 0 - 1, 1) })
                ok = ok && (read(source, 0) == 106) && (read(source, 1) == 111)
                ok = ok && (read(source, 2) == 98) && (read(source, 3) == 115)
                ok = ok && (write(source, 3, 120) == 120) && (read(source, 3) == 120)
                source.freeze()
                ok = ok && failed(() => { write(source, 0, 1) })
                ok = ok && failed(() => { write(source, 4294967296, 300) })
                ok && (read(source, 0) == 106) && (source.size() == 4)
                """));
    }

    private static final String WARMED_SITES = """
            isError: (e) => { e.parent() === Error }
            read: (b, i) => { b[i] }
            write: (b, i, v) => { b[i] = v }
            unchanged: (b) => { (b[0] == 106) && (b[1] == 111) && (b[2] == 98) && (b[3] == 115) && (b.size() == 4) }
            """;

    /*
     * A Bytes read site warmed with valid indexes signals the guest Error
     * for every invalid signed long index and keeps answering valid reads.
     */
    @Test
    void warmedBytesReadSiteSignalsInvalidIndexesAndKeepsReading() {
        StringBuilder body = new StringBuilder(SOURCE + WARMED_SITES + """
                ok: true
                k: 0
                while(k < 20) {
                    ok = ok && (read(source, 0) == 106) && (read(source, 3) == 115)
                    k = k + 1
                }
                """);
        for (String index : List.of("0 - 1", "4", "5", "2147483648",
                "9223372036854775807", "0 - 9223372036854775807 - 1")) {
            body.append("ok = ok && Error.handle(() => { read(source, ").append(index)
                    .append("); false }, (caught) => isError(caught))\n")
                    .append("ok = ok && (read(source, 1) == 111)\n");
        }
        body.append("ok && unchanged(source)");
        assertTrue(evalBoolean(body.toString()));
    }

    /*
     * A Bytes write site warmed with valid octets rejects invalid indexes,
     * octets outside 0..255 and FROZEN receivers (also with an invalid
     * index) without changing the content, and keeps writing afterwards.
     */
    @Test
    void warmedBytesWriteSiteRejectsInvalidWritesWithoutChanges() {
        assertTrue(evalBoolean(SOURCE + WARMED_SITES + """
                ok: true
                k: 0
                while(k < 20) {
                    ok = ok && (write(source, 1, 111) == 111)
                    k = k + 1
                }
                ok = ok && Error.handle(() => { write(source, 4, 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(source, 0 - 1, 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(source, 9223372036854775807, 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(source, 0, 0 - 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(source, 0, 256); false }, (caught) => isError(caught))
                ok = ok && unchanged(source) && (write(source, 2, 98) == 98)
                first: Error.handle(() => { write(source, 0, 256) }, (caught) => caught)
                second: Error.handle(() => { read(source, 4) }, (caught) => caught)
                ok = ok && (first !== second) && isError(first) && isError(second)
                frozen: Encoding.UTF8.encode("jobs")
                k = 0
                while(k < 5) {
                    ok = ok && (write(frozen, 0, 106) == 106)
                    k = k + 1
                }
                frozen.freeze()
                ok = ok && Error.handle(() => { write(frozen, 0, 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(frozen, 9, 1); false }, (caught) => isError(caught))
                ok = ok && Error.handle(() => { write(frozen, 0, 300); false }, (caught) => isError(caught))
                ok && unchanged(frozen) && (read(frozen, 3) == 115) && unchanged(source)
                """));
    }

    @Test
    void bytesOctetsCombineWithBooleanOperators() {
        String isAlpha = "isAlpha: (octet) => {\n"
                + "    ((octet >= 65) && (octet <= 90)) ||\n"
                + "        ((octet >= 97) && (octet <= 122))\n"
                + "}\n";
        assertTrue(evalBoolean(SOURCE + isAlpha + "isAlpha(source[0]) === true"));
        assertTrue(evalBoolean(SOURCE + isAlpha + "isAlpha(source[3]) === true"));
        assertTrue(evalBoolean(SOURCE + isAlpha + "isAlpha(48) === false"));
        assertEquals(1L, evalLong(SOURCE
                + "octet: source[0]\nhit: 0\n"
                + "if((octet >= 97) && (octet <= 122)) { hit = 1 }\nhit"));
    }

    @Test
    void isAlphaAcceptsEveryOctetOfJobsAndRejectsOthers() {
        String isAlpha = "isAlpha: (octet) => {\n"
                + "    ((octet >= 65) && (octet <= 90)) ||\n"
                + "        ((octet >= 97) && (octet <= 122))\n"
                + "}\n";
        assertEquals(4L, evalLong(SOURCE + isAlpha
                + "count: 0\n"
                + "source.each((octet) => {\n"
                + "    (isAlpha(octet) === true).ifTrue(() => { count = count + 1 })\n"
                + "})\ncount"));
        for (int index = 0; index < 4; index++) {
            assertTrue(evalBoolean(SOURCE + isAlpha
                    + "isAlpha(source[" + index + "]) === true"));
        }
        for (long octet : new long[] {0, 48, 57, 64, 91, 96, 123, 255}) {
            assertTrue(evalBoolean(isAlpha + "isAlpha(" + octet + ") === false"));
        }
        for (long octet : new long[] {65, 90, 97, 122}) {
            assertTrue(evalBoolean(isAlpha + "isAlpha(" + octet + ") === true"));
        }
    }

    @Test
    void appendPreservesEveryOctetAcrossStorageGrowthAndAnswersItsArgument() {
        assertTrue(evalBoolean("""
                bytes: Encoding.UTF8.encode("")
                send: (b, v) => { b.add(v) }
                composed: (b, v) => {
                    value: () => { v }
                    result: b.add(value())
                    result
                }
                ok: true
                index: 0
                while(index < 2048) {
                    value: index.mod(256)
                    ok = ok && (send(bytes, value) === value)
                    ok = ok && (composed(bytes, value) === value)
                    index = index + 1
                }
                ok = ok && (bytes.size() == 4096)
                index = 0
                while(index < bytes.size()) {
                    ok = ok && (bytes[index] == index.div(2).mod(256))
                    index = index + 1
                }
                bytes[0] = 255
                ok && (bytes[0] == 255) && (bytes.removeAt(0) == 255) && (bytes.size() == 4095)
                """));
    }

    @Test
    void appendAdmissionErrorsAreGuestErrorsAndLeaveBytesUnchanged() {
        assertTrue(evalBoolean("""
                send: (b, v) => { b.add(v) }
                composed: (b, v) => {
                    value: () => { v }
                    result: b.add(value())
                    result
                }
                open: Encoding.UTF8.encode("jobs")
                closed: Encoding.UTF8.encode("jobs")
                frozen: Encoding.UTF8.encode("jobs")
                closed.close()
                frozen.freeze()
                invalid: [0 - 1, 256, 9223372036854775807, 0 - 9223372036854775807 - 1,
                    true, false, 1.5, 1.0, "x", null]
                ok: true
                for(source in [open, closed, frozen]) {
                    for(value in invalid) {
                        first: Error.handle(() => { send(source, value); null }, (e) => { e })
                        second: Error.handle(() => { composed(source, value); null }, (e) => { e })
                        ok = ok && (first !== null) && (second !== null) && (first !== second) &&
                            (first.parent() === Error) && (second.parent() === Error) &&
                            (source.size() == 4) && (source[0] == 106) && (source[1] == 111) &&
                            (source[2] == 98) && (source[3] == 115)
                    }
                }
                for(source in [closed, frozen]) {
                    for(value in [0, 1, 255]) {
                        first: Error.handle(() => { send(source, value); null }, (e) => { e })
                        second: Error.handle(() => { composed(source, value); null }, (e) => { e })
                        ok = ok && (first.parent() === Error) && (second.parent() === Error) &&
                            (source.size() == 4) && (source[0] == 106) && (source[3] == 115)
                    }
                }
                ok
                """));
    }

    @Test
    void warmedAppendSitesObserveReceiverAndDelegatedRedefinitionsAndRestoration() {
        assertTrue(evalBoolean("""
                standardFactory: Encoding.UTF8.encode("").parent()
                factory: standardFactory {}
                a: factory()
                b: factory()
                send: (receiver, value) => { receiver.add(value) }
                composed: (receiver, value) => {
                    argument: () => { value }
                    result: receiver.add(argument())
                    result
                }
                ok: true
                index: 0
                while(index < 32) {
                    ok = ok && (send(a, 127) == 127) && (composed(b, 128) == 128)
                    index = index + 1
                }
                hits: 0
                a.add: (value) => { hits = hits + 1; value + 1000 }
                index = 0
                while(index < 8) {
                    ok = ok && (send(a, 1) == 1001) && (composed(a, 2) == 1002)
                    ok = ok && (send(b, 254) == 254) && (composed(b, 255) == 255)
                    index = index + 1
                }
                ok = ok && (hits == 16) && (a.size() == 32) && (b.size() == 48)
                a.add = (value) => { hits = hits + 1; value + 4000 }
                ok = ok && (send(a, 1) == 4001) && (composed(a, 2) == 4002)
                a.removeSlot("add")
                ok = ok && (send(a, 0) == 0) && (composed(a, 255) == 255)
                factory.add: (value) => { hits = hits + 1; value + 2000 }
                ok = ok && (send(a, 1) == 2001) && (composed(b, 2) == 2002)
                ok = ok && (a.size() == 34) && (b.size() == 48)
                factory.removeSlot("add")
                ordinary: { add: (value) => { value + 3000 } }
                ok = ok && (send(ordinary, 1) == 3001) && (composed(ordinary, 2) == 3002)
                ok && (send(a, 1) == 1) && (composed(b, 2) == 2) && (hits == 20)
                """));
    }

    @Test
    void appendSelectionFollowsArgumentEvaluationAndExtractedMethodsKeepTheirSelection() {
        assertTrue(evalBoolean(SOURCE + """
                send: (b, argument) => { b.add(argument()) }
                ordinaryArgument: () => { 1 }
                index: 0
                while(index < 32) {
                    send(source, ordinaryArgument)
                    index = index + 1
                }
                saved: source.add
                hits: 0
                argument: () => {
                    source.add: (value) => { hits = hits + 1; value + 1000 }
                    7
                }
                // D237 ordinary sends evaluate their arguments before selection.
                result: send(source, argument)
                ok: (result == 1007) && (hits == 1) && (source.size() == 36)
                // The extracted method was selected before this argument runs.
                ok = ok && (saved(8) == 8) && (source[36] == 8)
                source.removeSlot("add")
                ok && (source.add(9) == 9) && (source[37] == 9)
                """));
    }

    @Test
    void redefinedAppendCanSuspendAndKeepsItsEffectsAndReturnHome() {
        assertTrue(evalBoolean(SOURCE + """
                send: (receiver, value) => { receiver.add(value) }
                index: 0
                while(index < 32) {
                    send(source, 1)
                    index = index + 1
                }
                hits: 0
                source.add: (value) => {
                    hits = hits + 1
                    pending: (() => { value + 100 }).future()
                    ^ pending.value()
                    0
                }
                result: (() => { send(source, 7) }).future().value()
                ok: (result == 107) && (hits == 1) && (source.size() == 36)
                source.removeSlot("add")
                ok && (send(source, 255) == 255) && (source[36] == 255)
                """));
    }

    @Test
    void bothAppendOperationsSpecializeTheStandardSelection(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("bytes-append.protos");
        Files.writeString(file, """
                bytes: Encoding.UTF8.encode("")
                value: () => { 128 }
                input: Encoding.UTF8.encode("A")
                send: () => { bytes.add(127) }
                composed: () => {
                    result: bytes.add(value())
                    result
                }
                indexed: () => {
                    index: 0
                    result: bytes.add(input[index])
                    result
                }
                redefine: () => { bytes.add: (v) => { v + 1000 } }
                restore: () => { bytes.removeSlot("add") }
                """);
        try (ProtosStandaloneHostedSession session = ProtosStandaloneHostedSession.open(
                Path.of("protos", "lib", "core"), file)) {
            assertEquals(ProtosExecutionOutcome.State.COMPLETED, session.initialOutcome().state());
            for (String function : List.of("send", "composed", "indexed")) {
                var prepared = session.prepareTopLevel(function);
                ProtosBytecodeRootNode root = (ProtosBytecodeRootNode)
                        prepared.hostExecutableForTesting().target.getRootNode();
                root.getBytecodeNode().setUncachedThreshold(0);
                long expected = switch (function) {
                    case "send" -> 127L;
                    case "composed" -> 128L;
                    case "indexed" -> 65L;
                    default -> throw new AssertionError(function);
                };
                for (int index = 0; index < 32; index++) {
                    assertEquals(expected, prepared.executable().execute().asLong());
                }
                assertTrue(root == session.prepareTopLevel(function)
                        .hostExecutableForTesting().target.getRootNode());

                var selections = root.getBytecodeNode().getInstructionsAsList().stream()
                        .filter(i -> i.getName().startsWith("c.GetMethod"))
                        .toList();
                assertEquals(1, selections.size(), function);
                Object selectionNode = null;
                for (var argument : selections.get(0).getArguments()) {
                    if (argument.getKind().name().equals("NODE_PROFILE")) {
                        selectionNode = argument.asCachedNode();
                        break;
                    }
                }
                assertTrue(selectionNode != null, function);
                var cacheField = selectionNode.getClass().getDeclaredField("representationInheritedShared_cache");
                cacheField.setAccessible(true);
                Object entry = cacheField.get(selectionNode);
                assertTrue(entry != null, function + ": shared Bytes inherited selection installed");
                var selectionField = entry.getClass().getDeclaredField("shared_");
                selectionField.setAccessible(true);
                var selection = (ProtosValueLookup.StructuralSelection) selectionField.get(entry);
                // Shared entries retain Shapes and property access, not installation owners.
                // Runtime guards validate their live chains; this inherited standard chain is frozen.
                assertTrue(selection.isOwnerFree(), function);
                assertTrue(selection.allShapesFrozen(), function);

                boolean binary = !function.equals("composed");
                String operation = binary
                        ? "c.CallBinaryMethod"
                        : "c.CallUnaryMethod";

                var instructions = root.getBytecodeNode()
                        .getInstructionsAsList();

                var calls = instructions.stream()
                        .filter(i -> i.getName().startsWith(operation))
                        .toList();

                assertEquals(1, calls.size(), instructions.toString());

                Object cachedNode = null;
                for (var argument : calls.get(0).getArguments()) {
                    if (argument.getKind().name().equals("NODE_PROFILE")) {
                        cachedNode = argument.asCachedNode();
                        break;
                    }
                }

                assertTrue(cachedNode != null, function);

                // Generated DSL state layout:
                // CallBinaryMethod: callStandardBytesAdd is bit 4.
                // CallUnaryMethod: callStandardBytesAdd is bit 2.
                // A primitive specialization can be active even when
                // its operand producer cannot be quickened.
                int expectedState = binary ? (1 << 4) : (1 << 2);

                var stateField = cachedNode.getClass()
                        .getDeclaredField("state_0_");
                stateField.setAccessible(true);

                int actualState = stateField.getInt(cachedNode);

                assertEquals(expectedState, actualState,
                        function + ": expected only standard append specialization; "
                                + calls.get(0));

                System.out.println(
                        "STANDARD_BYTES_APPEND=" + function
                                + " STATE=" + actualState
                                + " INSTRUCTION=" + calls.get(0).getName());
            }
            session.prepareTopLevel("redefine").executable().execute();
            assertEquals(1127L, session.prepareTopLevel("send").executable().execute().asLong());
            assertEquals(1128L, session.prepareTopLevel("composed").executable().execute().asLong());
            assertEquals(1065L, session.prepareTopLevel("indexed").executable().execute().asLong());
            session.prepareTopLevel("restore").executable().execute();
            assertEquals(127L, session.prepareTopLevel("send").executable().execute().asLong());
            assertEquals(128L, session.prepareTopLevel("composed").executable().execute().asLong());
            assertEquals(65L, session.prepareTopLevel("indexed").executable().execute().asLong());
        }
    }

    private static boolean signals(String body) {
        return evalBoolean(
                "Error.handle(() => {\n" + body + "\nfalse\n}, (caught) => true)");
    }

    private static long evalLong(String source) {
        try (Context context = context()) {
            return context.eval(ProtosLanguage.ID, source).asLong();
        }
    }

    private static boolean evalBoolean(String source) {
        try (Context context = context()) {
            return context.eval(ProtosLanguage.ID, source).asBoolean();
        }
    }

    private static Context context() {
        String core = Path.of("protos", "lib", "core").toAbsolutePath().toString();
        return Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).option("protos.CoreRoot", core).build();
    }
}
