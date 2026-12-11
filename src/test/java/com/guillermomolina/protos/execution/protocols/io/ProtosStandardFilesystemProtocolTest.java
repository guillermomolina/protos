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
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.runtime.*;

import com.guillermomolina.protos.runtime.ProtosBytesValue;
import com.guillermomolina.protos.runtime.io.ProtosFileValue;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemTreeObservationFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProtosStandardFilesystemProtocolTest {
    private static ProtosPrelude core() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
    }

    private static Fixture fixture() throws Exception {
        ProtosPrelude prelude = core();
        ProtosActivation activation = prelude.newModuleActivation();
        ProtosObjectValue bytesPrototype =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosStandardBytesProtocol.install(bytesPrototype);
        RecordingBackend backend = new RecordingBackend();
        ProtosObjectValue filesystem =
                ProtosStandardFilesystemProtocol.createCapability(
                        bytesPrototype, activation, backend);
        return new Fixture(prelude, activation, backend, filesystem);
    }

    @Test
    void capabilityIsHostProvisionedAndAbsentFromCorePrelude() throws Exception {
        Fixture x = fixture();
        assertTrue(x.prelude.bindings().readLocalSlot("Filesystem").isEmpty());
        assertTrue(x.filesystem instanceof ProtosFilesystemValue);
        assertEquals(
                Set.of("open", "replace", "remove", "entries"),
                x.filesystem.localSlotsSnapshot().keySet());
        // D171: captureTree is no longer a standard Filesystem selector.
        assertFalse(x.filesystem.hasLocalSlot("captureTree"));
        assertTrue(x.filesystem.hasLocalSlot("open"));
        assertTrue(x.filesystem.hasLocalSlot("replace"));
        assertTrue(x.filesystem.hasLocalSlot("remove"));
        assertSame(ProtosObjectValue.rootObject(), x.filesystem.parent().orElseThrow());
    }

    @Test
    void defaultOpenMaterializesExactReadFileCapability() throws Exception {
        Fixture x = fixture();
        ProtosFutureValue future =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "open",
                                List.of(path(x.prelude, "data.bin")),
                                x.activation);

        Invocation invocation = x.backend.invocations.remove();
        assertEquals(new ProtosPathComponents(List.of("data.bin")), invocation.path);
        assertTrue(invocation.options.readAccess());
        assertFalse(invocation.options.writeAccess());
        assertEquals(
                ProtosFilesystemOpenOptions.Creation.EXISTING,
                invocation.options.creation());
        assertFalse(invocation.options.truncateInitialContent());

        AtomicInteger releases = new AtomicInteger();
        invocation.completion.succeeded(
                new ReadResource(),
                new ProtosFileFlow.Capabilities(
                        true, false, false, false, false, false),
                releases::incrementAndGet);
        dispatch(x);

        assertEquals(ProtosFutureValue.State.RESOLVED, future.state());
        ProtosObjectValue file =
                (ProtosObjectValue) future.resolvedValue().orElseThrow();
        assertTrue(file instanceof ProtosFileValue);
        assertTrue(file.hasLocalSlot("read"));
        assertTrue(file.hasLocalSlot("close"));
        assertFalse(file.hasLocalSlot("write"));
        assertFalse(file.hasLocalSlot("flush"));
        assertEquals(0, releases.get());
    }

    @Test
    void writableOpenMaterializesPositionedFileWithZeroInitialLogicalPosition() throws Exception {
        Fixture x = fixture();
        ProtosFutureValue future =
                open(x, path(x.prelude, "log.bin"), FALSE, TRUE, FALSE, FALSE, FALSE);

        Invocation invocation = x.backend.invocations.remove();
        assertFalse(invocation.options.readAccess());
        assertTrue(invocation.options.writeAccess());

        invocation.completion.succeeded(
                new PositionedWriteSeekResource(),
                new ProtosFileFlow.Capabilities(
                        false, true, true, false, false, false),
                () -> {});
        dispatch(x);

        ProtosObjectValue file =
                (ProtosObjectValue) future.resolvedValue().orElseThrow();
        assertTrue(file.hasLocalSlot("write"));
        assertTrue(file.hasLocalSlot("seekToEnd"));
        assertFalse(file.hasLocalSlot("append"));
        ProtosFutureValue position =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                file, "position", List.of(), x.activation);
        assertEquals(String.valueOf("0"), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(position.resolvedValue().orElseThrow()));
    }

    // D241-B: the five options are ordinary parameters; there is no options object and no
    // append option. D237 association Errors (unknown or colliding labels) need real Protos
    // source and are covered by ProtosEmbeddedFilesystemTest; these Java-side invocations are
    // positional only and check defaults, bound values, validation and Futures.
    @Test
    void retiredOptionsObjectIsNotACompatibleApi() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue legacy = ordinaryOptions();
        legacy.createLocalSlot("read", TRUE);
        // A positional options object now binds the read parameter and is not a Boolean.
        assertInvalid(x, open(x, path(x.prelude, "a"), legacy));
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void omittedOptionsMaterializeTheDefaultsExactly() throws Exception {
        Fixture x = fixture();
        open(x, path(x.prelude, "a"));
        open(x, path(x.prelude, "b"), TRUE, FALSE, FALSE, FALSE, FALSE);
        ProtosFilesystemOpenOptions omitted = x.backend.invocations.remove().options;
        ProtosFilesystemOpenOptions explicit = x.backend.invocations.remove().options;
        for (ProtosFilesystemOpenOptions options : List.of(omitted, explicit)) {
            assertTrue(options.readAccess());
            assertFalse(options.writeAccess());
            assertEquals(ProtosFilesystemOpenOptions.Creation.EXISTING, options.creation());
            assertFalse(options.truncateInitialContent());
        }
    }

    @Test
    void creationAndTruncateOptionsAreCapturedOnceBeforeTheBackend() throws Exception {
        Fixture x = fixture();
        open(x, path(x.prelude, "c"), FALSE, TRUE, TRUE, FALSE, FALSE);
        open(x, path(x.prelude, "n"), TRUE, TRUE, FALSE, TRUE, FALSE);
        open(x, path(x.prelude, "t"), FALSE, TRUE, FALSE, FALSE, TRUE);
        open(x, path(x.prelude, "w"), FALSE, TRUE, TRUE, FALSE, TRUE);

        ProtosFilesystemOpenOptions create = x.backend.invocations.remove().options;
        assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE, create.creation());
        assertFalse(create.readAccess());
        assertTrue(create.writeAccess());
        assertFalse(create.truncateInitialContent());
        ProtosFilesystemOpenOptions createNew = x.backend.invocations.remove().options;
        assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE_NEW, createNew.creation());
        assertTrue(createNew.readAccess());
        ProtosFilesystemOpenOptions truncate = x.backend.invocations.remove().options;
        assertEquals(ProtosFilesystemOpenOptions.Creation.EXISTING, truncate.creation());
        assertTrue(truncate.truncateInitialContent());
        ProtosFilesystemOpenOptions writer = x.backend.invocations.remove().options;
        assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE, writer.creation());
        assertTrue(writer.truncateInitialContent());
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void invalidOptionCombinationsFailBeforeBackendAuthority() throws Exception {
        Fixture x = fixture();
        // No access.
        assertInvalid(x, open(x, path(x.prelude, "a"), FALSE, FALSE, FALSE, FALSE, FALSE));
        // create and createNew together.
        assertInvalid(x, open(x, path(x.prelude, "b"), TRUE, TRUE, TRUE, TRUE, FALSE));
        // truncate without write.
        assertInvalid(x, open(x, path(x.prelude, "c"), TRUE, FALSE, FALSE, FALSE, TRUE));
        assertInvalid(x, open(x, path(x.prelude, "d"), TRUE, FALSE, TRUE, FALSE, TRUE));
        // A non-Path target.
        assertInvalid(x, open(x, new ProtosStringValue("e")));
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void optionValuesMustBeExactBooleans() throws Exception {
        Fixture x = fixture();
        List<Object> nonBooleans =
                List.of(
                        ProtosNumericValueSupport.integer(1),
                        ProtosNullValue.INSTANCE,
                        new ProtosStringValue("true"),
                        new ProtosObjectValue(ProtosObjectValue.rootObject()),
                        new ProtosBytesValue(new ProtosObjectValue(ProtosObjectValue.rootObject())));
        for (int index = 0; index < 5; index++) {
            for (Object value : nonBooleans) {
                // Every other option is a valid read-only selection.
                Object[] options = {TRUE, FALSE, FALSE, FALSE, FALSE};
                options[index] = value;
                Object[] arguments = new Object[6];
                arguments[0] = path(x.prelude, "o");
                System.arraycopy(options, 0, arguments, 1, 5);
                assertInvalid(x, open(x, arguments));
            }
        }
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void failedOpensAnswerIndependentFutures() throws Exception {
        Fixture x = fixture();
        ProtosFutureValue first = open(x, path(x.prelude, "a"), FALSE, FALSE, FALSE, FALSE, FALSE);
        ProtosFutureValue second = open(x, path(x.prelude, "a"), FALSE, FALSE, FALSE, FALSE, FALSE);
        assertNotSame(first, second);
        assertNotSame(first.failedError().orElseThrow(), second.failedError().orElseThrow());
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void sourceOpenIsBoundPerCapabilityAndExposesNoBridge() throws Exception {
        Fixture x = fixture();
        ProtosClosureValue open =
                assertInstanceOf(
                        ProtosClosureValue.class,
                        x.filesystem.readLocalSlot("open").orElseThrow());
        assertNotNull(open.definition());
        assertTrue(open.executionPlan().isPresent());
        assertTrue(open.nativeBody().isEmpty());
        assertNotSame(x.prelude.filesystemOpenMethodForRuntime(), open);
        for (String hidden :
                List.of("_openNative", "_bridge", "options", "close", "captureTree",
                        "_coreFilesystemOpenBridge", "_coreFilesystemOpenMethod")) {
            assertFalse(x.filesystem.hasLocalSlot(hidden), hidden);
            assertTrue(x.prelude.bindings().readLocalSlot(hidden).isEmpty(), hidden);
        }
        ProtosFilesystemValue filesystem = (ProtosFilesystemValue) x.filesystem;
        assertNotNull(filesystem.openFlowForRuntime());
        assertThrows(
                IllegalStateException.class,
                () -> filesystem.bindOpenFlowForRuntime(filesystem.openFlowForRuntime()));

        // A second capability binds the same source method to its own flow only.
        Fixture other = fixture();
        assertNotSame(
                filesystem.openFlowForRuntime(),
                ((ProtosFilesystemValue) other.filesystem).openFlowForRuntime());
    }

    @Test
    void ordinaryDelegatingObjectCannotUseTheCapabilityFlow() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue child = new ProtosObjectValue(x.filesystem);
        ProtosFutureValue future =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                child, "open", List.of(path(x.prelude, "a")), x.activation);
        assertInvalid(x, future);
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void openBridgeRejectsNonCapabilityReceiversWithoutBackendEffects() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createOpenBridge();
        assertTrue(bridge.isFrozen());
        assertEquals(Set.of("open"), bridge.localSlotsSnapshot().keySet());
        ProtosObjectValue options = ordinaryOptions();
        List<Object> nonCapabilities =
                List.of(
                        new ProtosObjectValue(ProtosObjectValue.rootObject()),
                        new ProtosObjectValue(x.filesystem),
                        new ProtosFilesystemValue());
        for (Object receiver : nonCapabilities) {
            ProtosFutureValue future =
                    (ProtosFutureValue)
                            ProtosInvocation.invokeMessage(
                                    bridge,
                                    "open",
                                    List.of(receiver, path(x.prelude, "a"), options),
                                    x.activation);
            assertInvalid(x, future);
        }
        assertInvalid(
                x,
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                bridge, "open", List.of(x.filesystem), x.activation));
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void libraryBridgeIsFrozenPrivateAndAdmitsOnlyGenuineCapabilities() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        assertTrue(bridge.isFrozen());
        assertEquals(
                Set.of(
                        "support",
                        "isPath",
                        "metadata",
                        "entries",
                        "openExisting",
                        "createDirectory",
                        "openNew",
                        "remove",
                        "isEntropy",
                        "isFileCapability",
                        "setTimes", "isWritableFilesystem", "supportsPublication", "pathProfile",
                        "createPrivateDirectory", "openPrivateFile", "openWritableExisting",
                        "fileProfile", "setStagedMode", "commit", "removeOwned"),
                bridge.localSlotsSnapshot().keySet());
        assertEquals(
                Set.of("open", "replace", "remove", "entries"),
                x.filesystem.localSlotsSnapshot().keySet(),
                "no public Filesystem operation is added");
        assertFalse(x.prelude.bindings().hasLocalSlot(
                ProtosStandardFilesystemProtocol.LIBRARY_BRIDGE_SLOT));

        for (Object nonCapability :
                List.of(
                        new ProtosObjectValue(ProtosObjectValue.rootObject()),
                        new ProtosObjectValue(x.filesystem),
                        new ProtosFilesystemValue(),
                        path(x.prelude, "a"))) {
            assertEquals(-1L, invoke(x, bridge, "support", nonCapability));
            for (String operation :
                    List.of("metadata", "entries", "openExisting", "createDirectory", "openNew", "remove")) {
                assertInvalid(
                        x,
                        (ProtosFutureValue)
                                invoke(x, bridge, operation, nonCapability, path(x.prelude, "a")));
            }
        }
        assertSame(Boolean.TRUE, invoke(x, bridge, "isPath", path(x.prelude, "a")));
        assertSame(Boolean.FALSE, invoke(x, bridge, "isPath", new ProtosStringValue("a")));
        // Arity and receiver are validated before anything else.
        assertInvalid(x, (ProtosFutureValue) invoke(x, bridge, "metadata", x.filesystem));
        assertInvalid(
                x,
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                new ProtosObjectValue(bridge),
                                "metadata",
                                List.of(x.filesystem, path(x.prelude, "a")),
                                x.activation));
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void libraryBridgeRefusesProvidersWithoutStrongerContractsBeforeTheBackend() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        assertEquals(0L, invoke(x, bridge, "support", x.filesystem));
        for (String operation :
                List.of("metadata", "entries", "openExisting", "createDirectory", "openNew", "remove")) {
            assertIoError(
                    x,
                    (ProtosFutureValue)
                            invoke(x, bridge, operation, x.filesystem, path(x.prelude, "a")));
        }
        assertTrue(x.backend.invocations.isEmpty());
        assertTrue(x.backend.entriesCompletions.isEmpty());

        // A strict-read provider still cannot reach a mutation.
        LibraryBackend reads = new LibraryBackend(ProtosStandardFilesystemProtocol.LibrarySupport.STRICT_READS);
        ProtosObjectValue readOnly =
                ProtosStandardFilesystemProtocol.createCapability(
                        x.prelude.bytesPrototypeForRuntime(), x.activation, reads);
        assertEquals(1L, invoke(x, bridge, "support", readOnly));
        for (String operation : List.of("createDirectory", "openNew", "remove")) {
            assertIoError(
                    x, (ProtosFutureValue) invoke(x, bridge, operation, readOnly, path(x.prelude, "a")));
        }
        assertEquals(0, reads.directories.get());
        assertTrue(reads.opens.isEmpty());
    }

    @Test
    void writableAuthorityIsIndependentOfLibraryMutationsAndPublicationSupport() throws Exception {
        Fixture x = fixture();
        var bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        ProtosStandardFilesystemProtocol.Backend writable = new ProtosStandardFilesystemProtocol.Backend() {
            @Override
            public boolean writableAuthority() {
                return true;
            }

            @Override
            public ProtosFilesystemOpenFlow.Cancellation open(ProtosPathComponents path,
                    ProtosFilesystemOpenOptions options, ProtosStandardFilesystemProtocol.OpenCompletion completion) {
                throw new AssertionError("support recognition must not acquire a File");
            }
        };
        var filesystem = ProtosStandardFilesystemProtocol.createCapability(
                x.prelude.bytesPrototypeForRuntime(), x.activation, writable);
        assertEquals(0L, invoke(x, bridge, "support", filesystem));
        assertSame(Boolean.TRUE, invoke(x, bridge, "isWritableFilesystem", filesystem));
        assertSame(Boolean.FALSE, invoke(x, bridge, "supportsPublication", filesystem));
        assertIoError(x, (ProtosFutureValue) invoke(x, bridge, "pathProfile", filesystem, path(x.prelude, "a")));
        assertSame(Boolean.FALSE, invoke(x, bridge, "isWritableFilesystem", x.filesystem));
        assertSame(Boolean.FALSE, invoke(x, bridge, "isWritableFilesystem", new ProtosObjectValue(filesystem)));
    }

    @Test
    void libraryBridgeReusesTheCapabilityFlowsWithStrictOptionTuples() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        LibraryBackend backend = new LibraryBackend(ProtosStandardFilesystemProtocol.LibrarySupport.MUTATIONS);
        ProtosFilesystemValue filesystem =
                (ProtosFilesystemValue)
                        ProtosStandardFilesystemProtocol.createCapability(
                                x.prelude.bytesPrototypeForRuntime(), x.activation, backend);
        assertEquals(2L, invoke(x, bridge, "support", filesystem));
        assertThrows(
                IllegalStateException.class,
                () -> filesystem.bindLibraryForRuntime(filesystem.libraryBindingForRuntime()),
                "the library binding is bound exactly once");

        invoke(x, bridge, "openExisting", filesystem, path(x.prelude, "r"));
        ProtosFilesystemOpenOptions read = backend.opens.remove();
        assertTrue(read.readAccess());
        assertFalse(read.writeAccess());
        assertEquals(ProtosFilesystemOpenOptions.Creation.EXISTING, read.creation());
        assertFalse(read.truncateInitialContent());

        invoke(x, bridge, "openNew", filesystem, path(x.prelude, "w"));
        ProtosFilesystemOpenOptions exclusive = backend.opens.remove();
        assertFalse(exclusive.readAccess());
        assertTrue(exclusive.writeAccess());
        assertEquals(ProtosFilesystemOpenOptions.Creation.CREATE_NEW, exclusive.creation());
        assertFalse(exclusive.truncateInitialContent());

        ProtosFutureValue created =
                (ProtosFutureValue) invoke(x, bridge, "createDirectory", filesystem, path(x.prelude, "d"));
        assertSame(Boolean.TRUE, created.resolvedValue().orElseThrow());
        assertEquals(1, backend.directories.get());

        ProtosFutureValue present =
                (ProtosFutureValue) invoke(x, bridge, "metadata", filesystem, path(x.prelude, "f"));
        ProtosArrayValue raw =
                assertInstanceOf(ProtosArrayValue.class, present.resolvedValue().orElseThrow());
        assertEquals(6, raw.indexedSize());
        assertEquals("regular", ((ProtosStringValue) raw.indexedAt(0)).value());
        assertEquals(9L, raw.indexedAt(1));
        assertEquals(-2L, raw.indexedAt(2));
        assertEquals(3L, raw.indexedAt(3));
        assertSame(Boolean.FALSE, raw.indexedAt(4));
        assertSame(Boolean.FALSE, raw.indexedAt(5));

        ProtosFutureValue absent =
                (ProtosFutureValue) invoke(x, bridge, "metadata", filesystem, path(x.prelude, "none"));
        assertEquals(
                0,
                assertInstanceOf(ProtosArrayValue.class, absent.resolvedValue().orElseThrow())
                        .indexedSize());
        assertInvalid(
                x,
                (ProtosFutureValue)
                        invoke(x, bridge, "metadata", filesystem, new ProtosStringValue("f")));
    }

    @Test
    void libraryBridgeRecognizesOnlyGenuineFilesAndEntropy() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        TimesResource resource = new TimesResource();
        ProtosObjectValue file = timesFile(x, resource, true);
        assertSame(Boolean.TRUE, invoke(x, bridge, "isFileCapability", file));
        for (Object nonFile :
                List.of(
                        new ProtosObjectValue(ProtosObjectValue.rootObject()),
                        new ProtosObjectValue(file),
                        new ProtosFileValue(),
                        x.filesystem,
                        path(x.prelude, "a"),
                        new ProtosStringValue("file"))) {
            assertSame(Boolean.FALSE, invoke(x, bridge, "isFileCapability", nonFile));
            assertSame(Boolean.FALSE, invoke(x, bridge, "isEntropy", nonFile));
        }
        assertSame(Boolean.FALSE, invoke(x, bridge, "isEntropy", file));
        assertThrows(
                IllegalStateException.class,
                () -> ((ProtosFileValue) file).bindFlowForRuntime(
                        ((ProtosFileValue) file).flowForRuntime()),
                "the File flow is bound exactly once");
        // Wrong arity and wrong receivers never reach a backend.
        assertInvalid(x, (ProtosFutureValue) invoke(x, bridge, "isFileCapability"));
        assertInvalid(x, (ProtosFutureValue) invoke(x, bridge, "setTimes", file, 0L, 0L, 0L));
        assertInvalid(
                x,
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                new ProtosObjectValue(bridge),
                                "setTimes",
                                List.of(file, 0L, 0L, 0L, 0L),
                                x.activation));
        assertTrue(resource.times.isEmpty());
    }

    @Test
    void libraryBridgeSetTimesAdmitsOnlyExactNativeComponents() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        TimesResource resource = new TimesResource();
        ProtosObjectValue file = timesFile(x, resource, true);
        for (Object nonFile :
                List.of(
                        new ProtosObjectValue(file),
                        new ProtosFileValue(),
                        x.filesystem,
                        new ProtosStringValue("file"))) {
            assertInvalid(
                    x, (ProtosFutureValue) invoke(x, bridge, "setTimes", nonFile, 0L, 0L, 0L, 0L));
        }
        for (Object component :
                List.of(1.0d, new ProtosStringValue("1"), Boolean.TRUE, ProtosNullValue.INSTANCE)) {
            assertInvalid(
                    x,
                    (ProtosFutureValue) invoke(x, bridge, "setTimes", file, component, 0L, 0L, 0L));
            assertInvalid(
                    x,
                    (ProtosFutureValue) invoke(x, bridge, "setTimes", file, 0L, component, 0L, 0L));
            assertInvalid(
                    x,
                    (ProtosFutureValue) invoke(x, bridge, "setTimes", file, 0L, 0L, component, 0L));
            assertInvalid(
                    x,
                    (ProtosFutureValue) invoke(x, bridge, "setTimes", file, 0L, 0L, 0L, component));
        }
        for (long nanoseconds : new long[] {-1L, 1_000_000_000L, Long.MIN_VALUE, Long.MAX_VALUE}) {
            assertInvalid(
                    x,
                    (ProtosFutureValue)
                            invoke(x, bridge, "setTimes", file, 0L, nanoseconds, 0L, 0L));
            assertInvalid(
                    x,
                    (ProtosFutureValue)
                            invoke(x, bridge, "setTimes", file, 0L, 0L, 0L, nanoseconds));
        }
        assertTrue(resource.times.isEmpty());

        ProtosFutureValue set =
                (ProtosFutureValue)
                        invoke(
                                x,
                                bridge,
                                "setTimes",
                                file,
                                Long.MIN_VALUE,
                                999_999_999L,
                                Long.MAX_VALUE,
                                0L);
        assertArrayEquals(
                new long[] {Long.MIN_VALUE, 999_999_999L, Long.MAX_VALUE, 0L},
                resource.times.remove());
        ProtosFileFlow.ChangeCompletion completion = resource.completions.remove();
        assertTrue(completion.commitChange());
        completion.succeeded();
        assertSame(file, set.resolvedValue().orElseThrow(), "resolves to the exact File");
    }

    @Test
    void libraryBridgeSetTimesRequiresWritableTimestampSupport() throws Exception {
        Fixture x = fixture();
        ProtosObjectValue bridge = ProtosStandardFilesystemProtocol.createLibraryBridge();
        TimesResource readOnlyResource = new TimesResource();
        ProtosObjectValue readOnly = timesFile(x, readOnlyResource, false);
        assertIoError(
                x, (ProtosFutureValue) invoke(x, bridge, "setTimes", readOnly, 0L, 0L, 0L, 0L));
        assertTrue(readOnlyResource.times.isEmpty(), "read-only access never gains timestamps");

        WriteOnlyResource unsupported = new WriteOnlyResource();
        ProtosObjectValue plain =
                ProtosStandardFileProtocol.create(
                        x.prelude.bytesPrototypeForRuntime(),
                        x.activation,
                        unsupported,
                        new ProtosFileFlow.Capabilities(false, true, false, false, false, false));
        assertSame(Boolean.TRUE, invoke(x, bridge, "isFileCapability", plain));
        assertIoError(x, (ProtosFutureValue) invoke(x, bridge, "setTimes", plain, 0L, 0L, 0L, 0L));
        assertEquals(0, unsupported.calls.get(), "no backend operation is invoked");
        assertFalse(plain.hasLocalSlot("setTimes"), "no public File selector is added");
    }

    private static ProtosObjectValue timesFile(
            Fixture x, TimesResource resource, boolean writable) {
        return ProtosStandardFileProtocol.create(
                x.prelude.bytesPrototypeForRuntime(),
                x.activation,
                resource,
                new ProtosFileFlow.Capabilities(true, writable, false, false, false, false));
    }

    /** Readable and writable resource with timestamp support that records each request. */
    private static final class TimesResource
            implements ProtosFileFlow.ReadableResource,
                    ProtosFileFlow.WritableResource,
                    ProtosFileFlow.TimestampResource {
        private final ArrayDeque<long[]> times = new ArrayDeque<>();
        private final ArrayDeque<ProtosFileFlow.ChangeCompletion> completions = new ArrayDeque<>();

        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position, int maxBytes, ProtosFileFlow.ReadCompletion completion) {
            completion.failed();
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            completion.failed(0);
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation setTimes(
                long accessedSeconds,
                long accessedNanoseconds,
                long modifiedSeconds,
                long modifiedNanoseconds,
                ProtosFileFlow.ChangeCompletion completion) {
            times.add(
                    new long[] {
                        accessedSeconds, accessedNanoseconds, modifiedSeconds, modifiedNanoseconds
                    });
            completions.add(completion);
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }

    /** Writable resource without timestamp support; counts every backend call. */
    private static final class WriteOnlyResource implements ProtosFileFlow.WritableResource {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            calls.incrementAndGet();
            completion.failed(0);
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }

    private static Object invoke(
            Fixture x, ProtosObjectValue bridge, String operation, Object... arguments) {
        return ProtosInvocation.invokeMessage(bridge, operation, List.of(arguments), x.activation);
    }

    /** Backend declaring one stronger library level; records only what reaches it. */
    private static final class LibraryBackend implements ProtosStandardFilesystemProtocol.Backend {
        private final ProtosStandardFilesystemProtocol.LibrarySupport support;
        private final ArrayDeque<ProtosFilesystemOpenOptions> opens = new ArrayDeque<>();
        private final AtomicInteger directories = new AtomicInteger();

        LibraryBackend(ProtosStandardFilesystemProtocol.LibrarySupport support) {
            this.support = support;
        }

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            opens.add(options);
            return () -> {};
        }

        @Override
        public com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow.Cancellation
                createDirectory(
                        ProtosPathComponents path,
                        com.guillermomolina.protos.runtime.io.ProtosFilesystemNamespaceMutationFlow
                                        .DirectoryCreationCompletion
                                completion) {
            directories.incrementAndGet();
            completion.commitDirectoryCreation(() -> true);
            return () -> {};
        }

        @Override
        public ProtosFilesystemTreeObservationFlow.Cancellation metadata(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.MetadataCompletion completion) {
            if (path.components().equals(List.of("none"))) {
                completion.absent();
            } else {
                completion.succeeded(
                        new ProtosFilesystemTreeObservationFlow.Metadata(
                                ProtosFilesystemTreeObservationFlow.EntryKind.REGULAR,
                                9L,
                                null,
                                null,
                                -2L,
                                3L));
            }
            return () -> {};
        }

        @Override
        public ProtosStandardFilesystemProtocol.LibrarySupport librarySupport() {
            return support;
        }
    }

    @Test
    void validNamespaceMutationOnUnsupportedBackendFailsAsIoError() throws Exception {
        Fixture x = fixture();

        ProtosFutureValue replace =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "replace",
                                List.of(
                                        path(x.prelude, "source.bin"),
                                        path(x.prelude, "target.bin")),
                                x.activation);
        ProtosFutureValue remove =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "remove",
                                List.of(path(x.prelude, "staging.bin")),
                                x.activation);

        assertIoError(x, replace);
        assertIoError(x, remove);
        assertTrue(x.backend.invocations.isEmpty());
    }

    @Test
    void mismatchedBackendAuthorityIsReleasedAndNeverExposedAsFile() throws Exception {
        Fixture x = fixture();
        ProtosFutureValue future =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "open",
                                List.of(path(x.prelude, "data.bin")),
                                x.activation);
        Invocation invocation = x.backend.invocations.remove();
        AtomicInteger releases = new AtomicInteger();

        invocation.completion.succeeded(
                new PositionedWriteResource(),
                new ProtosFileFlow.Capabilities(
                        false, true, false, false, false, false),
                releases::incrementAndGet);
        assertEquals(1, releases.get());
        dispatch(x);

        assertEquals(1, releases.get());
        assertEquals(ProtosFutureValue.State.FAILED, future.state());
        assertSame(
                x.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                future.failedError().orElseThrow().parent().orElseThrow());
    }

    @Test
    void hostThreadOpenCompletionMaterializesTheFileOnlyInTheOwningDomain() throws Exception {
        Fixture x = fixture();
        ProtosFutureValue future =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "open",
                                List.of(path(x.prelude, "data.bin")),
                                x.activation);
        Invocation invocation = x.backend.invocations.remove();
        AtomicInteger releases = new AtomicInteger();

        onHostThread(
                () ->
                        invocation.completion.succeeded(
                                new ReadResource(),
                                new ProtosFileFlow.Capabilities(
                                        true, false, false, false, false, false),
                                releases::incrementAndGet));

        assertEquals(ProtosFutureValue.State.PENDING, future.state());
        assertEquals(1, x.activation.executionDomain().runnableCount());

        dispatch(x);

        ProtosObjectValue file = (ProtosObjectValue) future.resolvedValue().orElseThrow();
        assertTrue(file instanceof ProtosFileValue);
        assertTrue(file.hasLocalSlot("read"));
        assertEquals(0, releases.get());
    }

    @Test
    void hostThreadEntriesCompletionMaterializesTheOrderedDescriptorArrayInTheOwner()
            throws Exception {
        Fixture x = fixture();
        ProtosFutureValue future =
                (ProtosFutureValue)
                        ProtosInvocation.invokeMessage(
                                x.filesystem,
                                "entries",
                                List.of(path(x.prelude, "root")),
                                x.activation);
        ProtosFilesystemTreeObservationFlow.EntriesCompletion completion =
                x.backend.entriesCompletions.remove();

        onHostThread(
                () ->
                        completion.succeeded(
                                List.of(
                                        new ProtosFilesystemTreeObservationFlow.Entry(
                                                "z",
                                                ProtosFilesystemTreeObservationFlow.EntryKind
                                                        .DIRECTORY),
                                        new ProtosFilesystemTreeObservationFlow.Entry(
                                                "a",
                                                ProtosFilesystemTreeObservationFlow.EntryKind
                                                        .REGULAR))));

        assertEquals(ProtosFutureValue.State.PENDING, future.state());
        dispatch(x);

        ProtosArrayValue entries = (ProtosArrayValue) future.resolvedValue().orElseThrow();
        assertSame(x.prelude.arrayPrototype(), entries.parent().orElseThrow());
        List<Object> descriptors = entries.indexedSnapshot();
        assertEquals(2, descriptors.size());
        assertDescriptor(descriptors.get(0), "z", "directory");
        assertDescriptor(descriptors.get(1), "a", "regular");
    }

    private static void assertDescriptor(Object value, String name, String kind) {
        ProtosObjectValue descriptor = (ProtosObjectValue) value;
        assertTrue(descriptor.isFrozen());
        assertEquals(Set.of("name", "kind"), descriptor.localSlotsSnapshot().keySet());
        assertEquals(
                name,
                ((ProtosStringValue) descriptor.readLocalSlot("name").orElseThrow()).value());
        assertEquals(
                kind,
                ((ProtosStringValue) descriptor.readLocalSlot("kind").orElseThrow()).value());
    }

    /** Runs one backend callback on a distinct host thread and joins it deterministically. */
    private static void onHostThread(Runnable callback) throws InterruptedException {
        Throwable[] failure = new Throwable[1];
        Thread host =
                new Thread(
                        () -> {
                            try {
                                callback.run();
                            } catch (Throwable t) {
                                failure[0] = t;
                            }
                        },
                        "filesystem-host-callback");
        host.start();
        host.join();
        assertNull(failure[0], "host callback failed");
    }

    private static void dispatch(Fixture x) {
        while (x.activation.executionDomain().dispatchOne()) {
            // Owner-domain delivery of backend completions outside the original call.
        }
    }

    private static void assertIoError(Fixture x, ProtosFutureValue future) {
        assertEquals(ProtosFutureValue.State.FAILED, future.state());
        assertSame(
                x.prelude.bindings().readLocalSlot("IOError").orElseThrow(),
                future.failedError().orElseThrow().parent().orElseThrow());
    }

    private static void assertInvalid(Fixture x, ProtosFutureValue future) {
        assertEquals(ProtosFutureValue.State.FAILED, future.state());
        assertSame(
                x.prelude.bindings().readLocalSlot("InvalidIOArgument").orElseThrow(),
                future.failedError().orElseThrow().parent().orElseThrow());
    }

    private static final Boolean TRUE = Boolean.TRUE;
    private static final Boolean FALSE = Boolean.FALSE;

    /** D241-B: positional open(path, read, write, create, createNew, truncate). */
    private static ProtosFutureValue open(Fixture x, Object... arguments) {
        return assertInstanceOf(
                ProtosFutureValue.class,
                ProtosInvocation.invokeMessage(
                        x.filesystem, "open", List.of(arguments), x.activation));
    }

    private static ProtosObjectValue ordinaryOptions() {
        return new ProtosObjectValue(ProtosObjectValue.rootObject());
    }

    private static ProtosPathValue path(ProtosPrelude prelude, String name) {
        return new ProtosPathValue(
                prelude.pathPrototype(), List.of(name));
    }

    private record Fixture(
            ProtosPrelude prelude,
            ProtosActivation activation,
            RecordingBackend backend,
            ProtosObjectValue filesystem) {}

    private static final class RecordingBackend
            implements ProtosStandardFilesystemProtocol.Backend {
        private final ArrayDeque<Invocation> invocations = new ArrayDeque<>();
        private final ArrayDeque<ProtosFilesystemTreeObservationFlow.EntriesCompletion>
                entriesCompletions = new ArrayDeque<>();

        @Override
        public ProtosFilesystemOpenFlow.Cancellation open(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            Invocation invocation = new Invocation(path, options, completion);
            invocations.add(invocation);
            return invocation.cancellations::incrementAndGet;
        }

        @Override
        public ProtosFilesystemTreeObservationFlow.Cancellation entries(
                ProtosPathComponents path,
                ProtosFilesystemTreeObservationFlow.EntriesCompletion completion) {
            entriesCompletions.add(completion);
            return () -> {};
        }
    }

    private static final class Invocation {
        private final ProtosPathComponents path;
        private final ProtosFilesystemOpenOptions options;
        private final ProtosStandardFilesystemProtocol.OpenCompletion completion;
        private final AtomicInteger cancellations = new AtomicInteger();

        private Invocation(
                ProtosPathComponents path,
                ProtosFilesystemOpenOptions options,
                ProtosStandardFilesystemProtocol.OpenCompletion completion) {
            this.path = path;
            this.options = options;
            this.completion = completion;
        }
    }

    private static final class ReadResource implements ProtosFileFlow.ReadableResource {
        @Override
        public ProtosFileFlow.Cancellation readAt(
                long position, int maxBytes, ProtosFileFlow.ReadCompletion completion) {
            completion.eof();
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }

    private static final class PositionedWriteResource
            implements ProtosFileFlow.WritableResource {
        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }

    private static final class PositionedWriteSeekResource
            implements ProtosFileFlow.WritableResource, ProtosFileFlow.SeekableResource {
        @Override
        public ProtosFileFlow.Cancellation writeAt(
                long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
            return () -> {};
        }

        @Override
        public ProtosFileFlow.Cancellation endPosition(
                ProtosFileFlow.IntegerCompletion completion) {
            completion.succeeded(17);
            return () -> {};
        }

        @Override
        public void close(ProtosFileFlow.CloseCompletion completion) {
            completion.succeeded();
        }
    }
}
