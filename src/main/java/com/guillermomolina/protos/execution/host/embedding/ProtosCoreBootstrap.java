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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.oracle.truffle.api.CallTarget;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSemanticTransferFamily;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class ProtosCoreBootstrap {
    private final ProtosSourceFileLoader sourceLoader;
    private final List<ProtosSemanticTransferFamily> semanticTransferFamilies;

    public ProtosCoreBootstrap() {
        this(new ProtosSourceFileLoader());
    }

    ProtosCoreBootstrap(ProtosSourceFileLoader sourceLoader) {
        this(sourceLoader, standardSemanticTransferFamilies());
    }

    private ProtosCoreBootstrap(
            ProtosSourceFileLoader sourceLoader,
            List<ProtosSemanticTransferFamily> semanticTransferFamilies) {
        this.sourceLoader =
                Objects.requireNonNull(sourceLoader, "sourceLoader");
        this.semanticTransferFamilies = List.copyOf(semanticTransferFamilies);
    }

    /**
     * PLAT051 test seam: a bootstrap whose Prelude authorizes exactly {@code families} instead of
     * the standard set. Authority still enters only through Prelude construction.
     */
    static ProtosCoreBootstrap withSemanticTransferFamiliesForTesting(
            List<ProtosSemanticTransferFamily> families) {
        return new ProtosCoreBootstrap(new ProtosSourceFileLoader(), families);
    }

    /**
     * The one Regex family descriptor (PLAT051-B). The same exact identity is authorized by every
     * standard Prelude and bound into the Regex module's private minting facility.
     */
    private static final ProtosRegexSemanticTransferFamily REGEX_FAMILY =
            new ProtosRegexSemanticTransferFamily();

    /**
     * Standard Library families authorized for PLAT051 semantic-value transfer. Each entry must be
     * an explicit semantic-portability contract of its owning standard module.
     */
    private static List<ProtosSemanticTransferFamily> standardSemanticTransferFamilies() {
        return List.of(REGEX_FAMILY);
    }

    public ProtosPrelude bootstrap(Path coreDirectory) throws IOException {
        return bootstrap(coreDirectory, ProtosModuleResolver.rejecting());
    }

    public ProtosPrelude bootstrap(Path coreDirectory, ProtosModuleResolver moduleResolver) throws IOException {
        Objects.requireNonNull(coreDirectory, "coreDirectory");
        Objects.requireNonNull(moduleResolver, "moduleResolver");

        // A private compiler Context is already entered and must not open a host Context; it
        // reuses this same single Core initialization.
        if (ProtosPolyglotExecutionContext.hasEnteredContextForRuntime()
                || ProtosPolyglotExecutionContext.hasEnteredCompilerContextForRuntime()) {
            return bootstrapEntered(coreDirectory, moduleResolver);
        }

        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        ProtosPrelude prelude = bootstrapInHost(coreDirectory, moduleResolver);
        if (entered != null) {
            entered.bindNumericFactoryPreludeForRuntime(prelude);
        }
        return prelude;
    }

    private ProtosPrelude bootstrapInHost(
            Path coreDirectory, ProtosModuleResolver moduleResolver) throws IOException {
        try (ProtosPolyglotExecutionContext bootstrapHost =
                ProtosPolyglotExecutionContext.open(
                        java.io.InputStream.nullInputStream(),
                        java.io.OutputStream.nullOutputStream(),
                        java.io.OutputStream.nullOutputStream())) {
            try {
                return bootstrapHost.callEntered(
                        () -> {
                            try {
                                return bootstrapEntered(coreDirectory, moduleResolver);
                            } catch (IOException failure) {
                                throw new java.io.UncheckedIOException(failure);
                            }
                        });
            } catch (java.io.UncheckedIOException failure) {
                throw failure.getCause();
            }
        }
    }

    private ProtosPrelude bootstrapEntered(
            Path coreDirectory, ProtosModuleResolver moduleResolver) throws IOException {
        requireStandardObject(coreDirectory);
        publishStandardRoot();

        ProtosObjectValue bootstrapContext =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosActivation bootstrapActivation =
                new ProtosActivation(
                        bootstrapContext,
                        List.of(),
                        bootstrapContext);

        sourceLoader
                .loadCore(coreDirectory, "Context.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Number.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Integer.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "SmallInteger.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "BigInteger.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Fraction.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Float.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Complex.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Error.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "InvalidReturn.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "error_taxonomy.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Array.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Any.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Capture.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "String.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Encoding.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Map.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "IdentityMap.protos")
                .call(bootstrapActivation);
        // D235-B1-F: the source-backed Range and InvertedRange prototypes need only Object,
        // Error, Integer and Array, all loaded above.
        sourceLoader
                .loadCore(coreDirectory, "Range.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Path.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "network/IpAddress.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "network/IpEndpoint.protos")
                .call(bootstrapActivation);
        // D241-B: the frozen private listen bridge is a bootstrap-local anchor captured by the
        // source-backed Network.listenTcp; like _coreResolverBridge it stays in this unpublished
        // bootstrap context and is never a Prelude binding, module member or Network slot.
        bootstrapContext.createLocalSlot(
                ProtosStandardNetworkProtocol.LISTEN_BRIDGE_SLOT,
                ProtosStandardNetworkProtocol.createListenBridge());
        sourceLoader
                .loadCore(coreDirectory, "network/Network.protos")
                .call(bootstrapActivation);
        bootstrapContext.createLocalSlot(
                ProtosStandardTcpConnectionProtocol.ABORT_BRIDGE_SLOT,
                ProtosStandardTcpConnectionProtocol.createAbortBridge());
        sourceLoader
                .loadCore(coreDirectory, "network/TcpConnection.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "network/TcpListener.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "network/TcpAcceptor.protos")
                .call(bootstrapActivation);
        // D223-A1: the frozen private Resolver bridge is a bootstrap-local anchor that the
        // source-backed Resolver methods resolve lexically when they run. Like _corePathKernel it
        // stays in this unpublished bootstrap context and is never a Prelude binding; the source
        // load itself only declares and invokes nothing. A failed load leaves no anchor behind.
        bootstrapContext.createLocalSlot(
                ProtosResolverHostFacility.BOOTSTRAP_SLOT,
                ProtosResolverHostFacility.createBridge());
        try {
            sourceLoader
                    .loadCore(coreDirectory, "network/Resolver.protos")
                    .call(bootstrapActivation);
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(ProtosResolverHostFacility.BOOTSTRAP_SLOT);
            throw failure;
        }
        // D243-C: private lexical bridge for the authority-free
        // source-backed Entropy protocol. No CSPRNG is initialized.
        bootstrapContext.createLocalSlot(
                ProtosEntropyHostFacility.BOOTSTRAP_SLOT,
                ProtosEntropyHostFacility.createBridge());
        try {
            sourceLoader
                    .loadCore(coreDirectory, "entropy/Entropy.protos")
                    .call(bootstrapActivation);
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(
                    ProtosEntropyHostFacility.BOOTSTRAP_SLOT);
            throw failure;
        }
        // D253-C1: private lexical bridge for the authority-free
        // source-backed Clock protocol. No clock is sampled.
        bootstrapContext.createLocalSlot(
                ProtosClockHostFacility.BOOTSTRAP_SLOT,
                ProtosClockHostFacility.createBridge());
        try {
            sourceLoader
                    .loadCore(coreDirectory, "clock/Clock.protos")
                    .call(bootstrapActivation);
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(
                    ProtosClockHostFacility.BOOTSTRAP_SLOT);
            throw failure;
        }
        // Private lexical bridge for the authority-free source-backed Timing protocol. Loading
        // samples no clock and creates no notification service.
        bootstrapContext.createLocalSlot(
                ProtosTimingHostFacility.BOOTSTRAP_SLOT,
                ProtosTimingHostFacility.createBridge());
        try {
            sourceLoader
                    .loadCore(coreDirectory, "timing/Timing.protos")
                    .call(bootstrapActivation);
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(
                    ProtosTimingHostFacility.BOOTSTRAP_SLOT);
            throw failure;
        }
        // EXTERNAL_PROCESS.md §1: private lexical bridge for the authority-free source-backed
        // external execution protocols. Loading only declares them: no grant, launcher, thread
        // or native resource exists until a host explicitly provisions a grant.
        bootstrapContext.createLocalSlot(
                ProtosExternalExecutionHostFacility.BOOTSTRAP_SLOT,
                ProtosExternalExecutionHostFacility.createBridge());
        try {
            for (String source : EXECUTION_PROTOCOL_SOURCES) {
                sourceLoader
                        .loadCore(coreDirectory, "execution/" + source + ".protos")
                        .call(bootstrapActivation);
            }
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(
                    ProtosExternalExecutionHostFacility.BOOTSTRAP_SLOT);
            throw failure;
        }
        sourceLoader
                .loadCore(coreDirectory, "Future.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Actor.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "Process.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "TextReader.protos")
                .call(bootstrapActivation);
        sourceLoader
                .loadCore(coreDirectory, "TextWriter.protos")
                .call(bootstrapActivation);
        // The Process module runtime exists before import.protos so that the source-backed import
        // policy can anchor its private bridge; constructing it observes and initializes nothing.
        ProtosModuleRuntime moduleRuntime = new ProtosModuleRuntime(moduleResolver);
        // Private lexical bridge of the source-backed import policy. Like the other bootstrap
        // bridges it stays in this unpublished context, never a Prelude binding nor a slot of
        // `import`, and it remains there because the policy Closure resolves it lexically.
        // Loading import.protos only declares the policy; no import runs.
        bootstrapContext.createLocalSlot(
                ProtosStandardImportProtocol.IMPORT_BRIDGE_SLOT,
                ProtosStandardImportProtocol.createImportBridge(moduleRuntime));
        try {
            sourceLoader
                    .loadCore(coreDirectory, "import.protos")
                    .call(bootstrapActivation);
        } catch (RuntimeException | Error failure) {
            bootstrapContext.removeLocalSlot(ProtosStandardImportProtocol.IMPORT_BRIDGE_SLOT);
            throw failure;
        }
        sourceLoader
                .loadCore(coreDirectory, "Bytes.protos")
                .call(bootstrapActivation);
        ProtosClosureValue filesystemOpenMethod =
                loadFilesystemOpenMethod(coreDirectory, bootstrapContext, bootstrapActivation);

        Object contextBinding =
                bootstrapContext
                        .readLocalSlot("Context")
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core bootstrap did not define Context"));
        if (!(contextBinding instanceof ProtosObjectValue contextPrototype)) {
            throw new IllegalStateException(
                    "Core Context binding is not an ordinary object");
        }
        if (contextPrototype.parent().orElse(null)
                != ProtosObjectValue.rootObject()) {
            throw new IllegalStateException(
                    "Core Context prototype must delegate directly to Object");
        }

        ProtosObjectValue numberPrototype =
                requirePrototype(
                        bootstrapContext, "Number", ProtosObjectValue.rootObject());
        ProtosObjectValue integerPrototype =
                requirePrototype(bootstrapContext, "Integer", numberPrototype);
        ProtosObjectValue smallIntegerPrototype =
                requirePrototype(
                        bootstrapContext, "SmallInteger", integerPrototype);
        ProtosObjectValue bigIntegerPrototype =
                requirePrototype(
                        bootstrapContext, "BigInteger", integerPrototype);
        ProtosObjectValue fractionPrototype =
                requirePrototype(bootstrapContext, "Fraction", numberPrototype);
        // The private kernel stays in the bootstrap context, where the Fraction source closures
        // resolve it; it is never published through the Prelude.
        ProtosObjectValue fractionKernel =
                requirePrototype(
                        bootstrapContext, "_coreFractionKernel", ProtosObjectValue.rootObject());
        ProtosObjectValue floatPrototype =
                requirePrototype(bootstrapContext, "Float", numberPrototype);
        ProtosObjectValue complexPrototype =
                requirePrototype(bootstrapContext, "Complex", numberPrototype);
        // Like the Fraction kernel, it stays private to the bootstrap context, where the Number,
        // Fraction and Complex source closures resolve it.
        ProtosObjectValue complexKernel =
                requirePrototype(
                        bootstrapContext, "_coreComplexKernel", ProtosObjectValue.rootObject());
        ProtosStandardNumberEqualityProtocol.install(numberPrototype);
        ProtosStandardNumberOrderingProtocol.install(numberPrototype);
        ProtosStandardHashSupport.installNumberHash(numberPrototype);
        ProtosStandardIntegerProtocol.install(integerPrototype);
        ProtosStandardIntegerProtocol.installConcreteRecognizers(
                smallIntegerPrototype, bigIntegerPrototype);
        ProtosStandardFractionProtocol.install(fractionPrototype, numberPrototype, fractionKernel);
        ProtosStandardFloatProtocol.install(floatPrototype);
        ProtosStandardComplexProtocol.install(complexPrototype, numberPrototype, complexKernel);
        ProtosStandardNumericConversionProtocol.install(integerPrototype, floatPrototype);

        Object errorBinding =
                bootstrapContext
                        .readLocalSlot("Error")
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core bootstrap did not define Error"));
        if (!(errorBinding instanceof ProtosObjectValue errorPrototype)) {
            throw new IllegalStateException(
                    "Core Error binding is not an ordinary object");
        }
        if (errorPrototype.parent().orElse(null)
                != ProtosObjectValue.rootObject()) {
            throw new IllegalStateException(
                    "Core Error prototype must delegate directly to Object");
        }
        ProtosStandardErrorProtocol.install(errorPrototype);

        Object invalidReturnBinding =
                bootstrapContext
                        .readLocalSlot("InvalidReturn")
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core bootstrap did not define InvalidReturn"));
        if (!(invalidReturnBinding
                instanceof ProtosObjectValue invalidReturnPrototype)) {
            throw new IllegalStateException(
                    "Core InvalidReturn binding is not an ordinary object");
        }
        if (invalidReturnPrototype.parent().orElse(null)
                != errorPrototype) {
            throw new IllegalStateException(
                    "Core InvalidReturn prototype must delegate directly to Error");
        }
        ProtosCoreErrorTaxonomy.validate(bootstrapContext, errorPrototype);

        Object arrayBinding =
                bootstrapContext
                        .readLocalSlot("Array")
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core bootstrap did not define Array"));
        if (!(arrayBinding instanceof ProtosObjectValue arrayPrototype)) {
            throw new IllegalStateException(
                    "Core Array binding is not an ordinary object");
        }
        if (arrayPrototype.parent().orElse(null)
                != ProtosObjectValue.rootObject()) {
            throw new IllegalStateException(
                    "Core Array prototype must delegate directly to Object");
        }
        ProtosStandardArrayProtocol.install(arrayPrototype);

        ProtosObjectValue anyPrototype = requirePrototype(
                bootstrapContext, "Any", ProtosObjectValue.rootObject());
        ProtosClosureValue anyMatchMethod = requireSourceBackedClosure(anyPrototype, "match");
        ProtosClosureValue objectMatchMethod =
                requireSourceBackedClosure(ProtosObjectValue.rootObject(), "match");
        ProtosClosureValue objectEqualsMethod =
                requireSourceBackedClosure(ProtosObjectValue.rootObject(), "==");
        requirePrototype(
                bootstrapContext, "Capture", ProtosObjectValue.rootObject());

        ProtosObjectValue stringPrototype =
                requirePrototype(
                        bootstrapContext, "String", ProtosObjectValue.rootObject());
        ProtosStandardStringProtocol.install(stringPrototype);
        ProtosStandardHashSupport.installStringHash(stringPrototype);
        ProtosObjectValue mapPrototype = requirePrototype(bootstrapContext, "Map", ProtosObjectValue.rootObject());
        ProtosStandardMapProtocol.install(mapPrototype);
        ProtosObjectValue identityMapPrototype = requirePrototype(bootstrapContext, "IdentityMap", ProtosObjectValue.rootObject());
        ProtosStandardIdentityMapProtocol.install(identityMapPrototype);
        // D235-B1-F: ordinary source-backed prototypes; no native protocol is installed.
        ProtosObjectValue rangePrototype =
                requirePrototype(bootstrapContext, "Range", ProtosObjectValue.rootObject());
        ProtosObjectValue invertedRangePrototype =
                requirePrototype(
                        bootstrapContext, "InvertedRange", ProtosObjectValue.rootObject());
        ProtosObjectValue pathPrototype = requirePrototype(bootstrapContext, "Path", ProtosObjectValue.rootObject());
        // The private kernel stays in the bootstrap context, where the Path source closures
        // resolve it; it is never published through the Prelude.
        ProtosObjectValue pathKernel =
                requirePrototype(bootstrapContext, "_corePathKernel", ProtosObjectValue.rootObject());
        ProtosStandardPathProtocol.install(pathPrototype, pathKernel);
        ProtosObjectValue ipAddressPrototype =
                requirePrototype(
                        bootstrapContext, "IpAddress", ProtosObjectValue.rootObject());
        ProtosStandardIpAddressProtocol.install(ipAddressPrototype);
        ProtosObjectValue ipEndpointPrototype =
                requirePrototype(
                        bootstrapContext, "IpEndpoint", ProtosObjectValue.rootObject());
        ProtosStandardIpEndpointProtocol.install(ipEndpointPrototype, ipAddressPrototype);
        // D172: the canonical IP families are runtime-retained standard objects published through
        // std:network modules, not public Prelude bindings.
        bootstrapContext.removeLocalSlot("IpAddress");
        bootstrapContext.removeLocalSlot("IpEndpoint");
        // D223-A1: the source-backed Resolver protocol and source-defined ResolutionError are
        // std:network/resolvers members, never public Prelude bindings.
        ProtosObjectValue resolverPrototype =
                requirePrototype(
                        bootstrapContext, "Resolver", ProtosObjectValue.rootObject());
        ProtosObjectValue resolutionErrorPrototype =
                requirePrototype(bootstrapContext, "ResolutionError", errorPrototype);
        bootstrapContext.removeLocalSlot("Resolver");
        bootstrapContext.removeLocalSlot("ResolutionError");
        resolverPrototype.freeze();
        resolutionErrorPrototype.freeze();

        // D243-C: retain Entropy privately, outside the public Prelude
        // and outside every standard module's exported members.
        ProtosObjectValue entropyPrototype =
                requirePrototype(
                        bootstrapContext,
                        "Entropy",
                        ProtosObjectValue.rootObject());
        bootstrapContext.removeLocalSlot("Entropy");
        entropyPrototype.freeze();
        // D253-C1: retain Clock privately, outside the public Prelude
        // and outside every standard module's exported members.
        ProtosObjectValue clockPrototype =
                requirePrototype(
                        bootstrapContext,
                        "Clock",
                        ProtosObjectValue.rootObject());
        bootstrapContext.removeLocalSlot("Clock");
        requireSourceBackedClosure(clockPrototype, "epochNanoseconds");
        clockPrototype.freeze();
        // Retain Timing privately, outside the public Prelude and every standard module.
        ProtosObjectValue timingPrototype =
                requirePrototype(
                        bootstrapContext,
                        "Timing",
                        ProtosObjectValue.rootObject());
        bootstrapContext.removeLocalSlot("Timing");
        requireSourceBackedClosure(timingPrototype, "monotonicNanoseconds");
        requireSourceBackedClosure(timingPrototype, "atNanoseconds");
        requireSourceBackedClosure(timingPrototype, "observeUntil");
        timingPrototype.freeze();
        // Retain the execution protocols privately, outside the public Prelude and every
        // standard module; their selectors must stay source-backed.
        ProtosPrelude.ExecutionProtocols executionProtocols =
                retainExecutionProtocols(bootstrapContext);
        ProtosObjectValue networkPrototype =
                requirePrototype(
                        bootstrapContext, "Network", ProtosObjectValue.rootObject());
        ProtosStandardNetworkProtocol.install(networkPrototype);
        ProtosObjectValue tcpConnectionPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreTcpConnectionPrototype",
                        ProtosObjectValue.rootObject());
        ProtosStandardTcpConnectionProtocol.install(tcpConnectionPrototype);
        bootstrapContext.removeLocalSlot("_coreTcpConnectionPrototype");
        ProtosObjectValue tcpListenerPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreTcpListenerPrototype",
                        ProtosObjectValue.rootObject());
        ProtosObjectValue tcpAcceptorPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreTcpAcceptorPrototype",
                        ProtosObjectValue.rootObject());
        ProtosStandardTcpAcceptorProtocol.install(tcpAcceptorPrototype);
        ProtosStandardTcpListenerProtocol.install(tcpListenerPrototype, tcpAcceptorPrototype);
        bootstrapContext.removeLocalSlot("_coreTcpListenerPrototype");
        bootstrapContext.removeLocalSlot("_coreTcpAcceptorPrototype");
        ProtosObjectValue futurePrototype = requirePrototype(bootstrapContext, "Future", ProtosObjectValue.rootObject());
        ProtosStandardFutureProtocol.install(futurePrototype);
        ProtosObjectValue processObject =
                requirePrototype(
                        bootstrapContext, "Process", ProtosObjectValue.rootObject());
        ProtosStandardProcessProtocol.install(processObject);
        ProtosObjectValue actorObject =
                requirePrototype(
                        bootstrapContext, "Actor", ProtosObjectValue.rootObject());
        ProtosObjectValue actorRefPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreActorRefPrototype",
                        ProtosObjectValue.rootObject());
        ProtosObjectValue groupRefPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreGroupRefPrototype",
                        ProtosObjectValue.rootObject());
        ProtosObjectValue sendOperationPrototype =
                requirePrototype(
                        bootstrapContext,
                        "_coreSendOperationPrototype",
                        ProtosObjectValue.rootObject());
        bootstrapContext.removeLocalSlot("_coreActorRefPrototype");
        bootstrapContext.removeLocalSlot("_coreGroupRefPrototype");
        bootstrapContext.removeLocalSlot("_coreSendOperationPrototype");
        ProtosObjectValue textReaderFactory =
                requirePrototype(
                        bootstrapContext, "TextReader", ProtosObjectValue.rootObject());
        ProtosObjectValue textWriterFactory =
                requirePrototype(
                        bootstrapContext, "TextWriter", ProtosObjectValue.rootObject());
        ProtosObjectValue importFacility =
                requirePrototype(
                        bootstrapContext, "import", ProtosObjectValue.rootObject());
        ProtosStandardActorProtocol actorProtocol =
                new ProtosStandardActorProtocol(
                        moduleRuntime, actorRefPrototype, sendOperationPrototype);
        actorProtocol.installGroupRefPrototype(groupRefPrototype);
        actorProtocol.installActorObject(actorObject);
        ProtosStandardImportProtocol.installImportFacility(importFacility);

        // Bytes is standardized but intentionally not a required Core-prelude binding.
        ProtosObjectValue bufferedBytesPrototype =
                requirePrototype(
                        bootstrapContext, "Bytes", ProtosObjectValue.rootObject());
        bootstrapContext.removeLocalSlot("Bytes");
        ProtosStandardBytesProtocol.install(bufferedBytesPrototype);

        ProtosObjectValue encodingPrototype =
                requirePrototype(
                        bootstrapContext, "Encoding", ProtosObjectValue.rootObject());
        ProtosStandardEncodingProtocol.install(
                encodingPrototype, bufferedBytesPrototype);

        ProtosStandardTextReaderProtocol.installFactory(
                textReaderFactory, bootstrapActivation);
        ProtosStandardTextWriterProtocol.installFactory(
                textWriterFactory, bootstrapActivation);
        // D167: the buffered byte factories are std:io standard-module members, not Core sources
        // or Prelude bindings.
        ProtosObjectValue bufferedReaderFactory =
                ProtosStandardBufferedByteIoProtocol.createReaderFactory(
                        bufferedBytesPrototype, bootstrapActivation);
        ProtosObjectValue bufferedWriterFactory =
                ProtosStandardBufferedByteIoProtocol.createWriterFactory(
                        bufferedBytesPrototype, bootstrapActivation);
        // D214 C1/S1: Vector and Matrix are std:math/linear_algebra members, not Prelude bindings.
        Map<String, ProtosObjectValue> linearAlgebraMembers =
                ProtosStandardLinearAlgebraProtocol.createModuleMembers();
        ProtosObjectValue vectorPrototype = linearAlgebraMembers.get("Vector");
        ProtosObjectValue matrixPrototype = linearAlgebraMembers.get("Matrix");

        if (bootstrapContext.hasLocalSlot("_coreRootObject")) {
            throw new IllegalStateException(
                    "Core bootstrap root seed already exists");
        }
        bootstrapContext.createLocalSlot(
                "_coreRootObject",
                ProtosObjectValue.rootObject());
        try {
            sourceLoader
                    .loadCore(coreDirectory, "prelude.protos")
                    .call(bootstrapActivation);
        } finally {
            bootstrapContext.removeLocalSlot("_coreRootObject");
        }
        ProtosObjectValue preludeBindings =
                requirePrototype(
                        bootstrapContext, "_corePreludeBindings", contextPrototype);
        bootstrapContext.removeLocalSlot("_corePreludeBindings");

        freezeSharedStandardGraph(
                bootstrapContext,
                preludeBindings,
                bufferedBytesPrototype,
                actorRefPrototype,
                groupRefPrototype,
                sendOperationPrototype,
                tcpConnectionPrototype,
                tcpListenerPrototype,
                ipAddressPrototype,
                ipEndpointPrototype,
                bufferedReaderFactory,
                bufferedWriterFactory,
                vectorPrototype,
                matrixPrototype,
                tcpAcceptorPrototype,
                entropyPrototype,
                clockPrototype,
                timingPrototype,
                executionProtocols.execution(),
                executionProtocols.childProcess(),
                executionProtocols.exitStatus(),
                executionProtocols.childStdin(),
                executionProtocols.childOutput());
        validateFrozenStandardGraph(
                bootstrapContext,
                preludeBindings,
                bufferedBytesPrototype,
                actorRefPrototype,
                groupRefPrototype,
                sendOperationPrototype,
                tcpConnectionPrototype,
                tcpListenerPrototype,
                ipAddressPrototype,
                ipEndpointPrototype,
                bufferedReaderFactory,
                bufferedWriterFactory,
                vectorPrototype,
                matrixPrototype,
                tcpAcceptorPrototype,
                entropyPrototype,
                clockPrototype,
                timingPrototype,
                executionProtocols.execution(),
                executionProtocols.childProcess(),
                executionProtocols.exitStatus(),
                executionProtocols.childStdin(),
                executionProtocols.childOutput());

        ProtosPrelude prelude = new ProtosPrelude(
                preludeBindings,
                contextPrototype,
                bufferedBytesPrototype,
                actorRefPrototype,
                tcpConnectionPrototype,
                tcpListenerPrototype,
                ipAddressPrototype,
                ipEndpointPrototype,
                standardModuleMembers(
                        ipAddressPrototype,
                        ipEndpointPrototype,
                        resolverPrototype,
                        resolutionErrorPrototype,
                        bufferedReaderFactory,
                        bufferedWriterFactory,
                        vectorPrototype,
                        matrixPrototype,
                        rangePrototype,
                        invertedRangePrototype,
                        pathKernel),
                semanticTransferFamilies,
                lazyStandardModuleMembers(),
                tcpAcceptorPrototype,
                filesystemOpenMethod,
                entropyPrototype,
                clockPrototype,
                executionProtocols,
                anyPrototype,
                anyMatchMethod,
                objectMatchMethod,
                objectEqualsMethod,
                requireSourceBackedClosure(integerPrototype, "negated"),
                requireSourceBackedClosure(integerPrototype, "%"),
                timingPrototype,
                requireSourceBackedClosure(floatPrototype, "negated"));
        // The source-backed facility hides its runtime behind guest code, so the Prelude keeps
        // that identity privately for runtimeForPrelude (semantic transfer and Actor consumers).
        prelude.bindModuleRuntimeForRuntime(moduleRuntime);
        /*
         * The numeric constructor belongs to the entered language Context from
         * the moment its Core exists; the first established Core keeps it.
         */
        ProtosLanguageContext languageContext =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (languageContext != null) {
            languageContext.bindNumericFactoryPreludeForRuntime(prelude);
        }
        return prelude;
    }

    /*
     * D241-B: declares the single source implementation of the public Filesystem open selector.
     * The private bridge stays in the unpublished bootstrap context as its lexical anchor (like
     * _corePathKernel and _coreResolverBridge); the method itself is captured privately for the
     * Prelude and removed from the context. Nothing is opened and the Closure is not executed.
     */
    private ProtosClosureValue loadFilesystemOpenMethod(
            Path coreDirectory,
            ProtosObjectValue bootstrapContext,
            ProtosActivation bootstrapActivation)
            throws IOException {
        String methodSlot = "_coreFilesystemOpenMethod";
        bootstrapContext.createLocalSlot(
                ProtosStandardFilesystemProtocol.OPEN_BRIDGE_SLOT,
                ProtosStandardFilesystemProtocol.createOpenBridge());
        sourceLoader
                .loadCore(coreDirectory, "filesystem/Open.protos")
                .call(bootstrapActivation);
        Object value =
                bootstrapContext
                        .readLocalSlot(methodSlot)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core Filesystem open method is missing"));
        if (!(value instanceof ProtosClosureValue method)
                || !method.hasSourceDefinitionForRuntime()
                || method.executionPlan().isEmpty()
                || method.nativeBody().isPresent()) {
            throw new IllegalStateException("Core Filesystem open method is not source-backed");
        }
        // PLAT084-C: the method keeps its language-owned plan; its captured bootstrap context and
        // private bridge stay local to this Core installation and are never globally published.
        bootstrapContext.removeLocalSlot(methodSlot);
        method.freeze();
        return method;
    }

    /**
     * Deferred runtime-owned initial members of standard modules (D205, LIB022-A).
     *
     * <p>Only the suppliers are registered here: each facility is created by
     * {@link ProtosPrelude#installStandardModuleMembersForRuntime} when an Actor-local instance of
     * its module initializes, never during Core bootstrap.
     */
    private static Map<
            ProtosModuleKey,
            Map<String, Supplier<ProtosObjectValue>>>
            lazyStandardModuleMembers() {
        return Map.ofEntries(
                Map.entry(
                        ProtosRuntimeMetadataFacility.MODULE_KEY,
                        Map.of(
                                ProtosRuntimeMetadataFacility.BOOTSTRAP_SLOT,
                                ProtosRuntimeMetadataFacility::createFacility)),
                // LIB022-B: std:inspect; its import is additionally guarded by protos.Inspect.
                Map.entry(
                        ProtosInspectFacility.MODULE_KEY,
                        Map.of(
                                ProtosInspectFacility.BOOTSTRAP_SLOT,
                                ProtosInspectFacility::createFacility)),
                // LIB029: generic synchronous lifecycle support; SQLite policy stays in Protos.
                Map.entry(
                        ProtosModuleKey.module("std:sqlite"),
                        Map.of(
                                "_terminalFutureFacility",
                                ProtosHttpAsyncFacility::createTerminalFacility)),
                // std:terminal/screen: terminal close Futures and Unicode property ranges.
                Map.entry(
                        ProtosModuleKey.module("std:terminal/screen"),
                        Map.of(
                                "_terminalFutureFacility",
                                ProtosHttpAsyncFacility::createTerminalFacility,
                                "_terminalUnicodeFacility",
                                ProtosRegexUnicodeFacility::createFacility)),
                // std:ffi: exact ordinary-object recognition and the lazy native context.
                Map.entry(
                        ProtosModuleKey.module("std:ffi"),
                        Map.of(
                                "_ffiObjectRecognitionFacility",
                                ProtosHttpAsyncFacility::createObjectRecognitionFacility,
                                // Lazy RootActor native context; acquires nothing at import.
                                ProtosForeignInteropFacility.FFI_NATIVE_CONTEXT_SLOT,
                                ProtosForeignInteropFacility::createNativeContextFacility)),
                // LIB025: the private asynchronous bridge of std:http/server.
                Map.entry(
                        ProtosHttpAsyncFacility.MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                // I126: the same private bridge for std:http/host and its Worker bootstrap.
                Map.entry(
                        ProtosHttpAsyncFacility.HOST_MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                Map.entry(
                        ProtosHttpAsyncFacility.HOST_WORKER_MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                // I127: the same private bridge for std:http/client.
                Map.entry(
                        ProtosHttpAsyncFacility.CLIENT_MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                // LIB026: the same private bridge for std:http/router and std:http/url_client.
                Map.entry(
                        ProtosHttpAsyncFacility.ROUTER_MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                Map.entry(
                        ProtosHttpAsyncFacility.URL_CLIENT_MODULE_KEY,
                        Map.of(
                                ProtosHttpAsyncFacility.BOOTSTRAP_SLOT,
                                ProtosHttpAsyncFacility::createFacility)),
                // I130-B: the private TLS backend bridge of std:tls/client.
                Map.entry(
                        ProtosTlsBackendFacility.MODULE_KEY,
                        Map.of(
                                ProtosTlsBackendFacility.BOOTSTRAP_SLOT,
                                ProtosTlsBackendFacility::createFacility)),
                // I159 / D244-C: private deferred HMAC-SHA256 bridge.
                Map.entry(
                        ProtosHmacSha256Facility.MODULE_KEY,
                        Map.of(
                                ProtosHmacSha256Facility.BOOTSTRAP_SLOT,
                                ProtosHmacSha256Facility::createFacility)),
                // I160 / D245-C: private deferred Argon2id password bridge.
                // Module initialization grants no entropy or ambient authority.
                Map.entry(
                        ProtosPasswordArgon2Facility.MODULE_KEY,
                        Map.of(
                                ProtosPasswordArgon2Facility.BOOTSTRAP_SLOT,
                                ProtosPasswordArgon2Facility::createFacility)));
    }

    /**
     * Exact runtime-owned initial members of standard modules (D172, D167, AUD006-A3, D187,
     * LIB015-B1, LIB015-C1, LIB020-A, LIB020-B, LIB021-A, I090-C, LIB024, D235-B1-F).
     *
     * <p>This is configuration for the general module-member seam in {@link ProtosPrelude}; module
     * creation itself has no knowledge of these keys.
     */
    private static Map<ProtosModuleKey, Map<String, ProtosObjectValue>> standardModuleMembers(
            ProtosObjectValue ipAddressPrototype,
            ProtosObjectValue ipEndpointPrototype,
            ProtosObjectValue resolverPrototype,
            ProtosObjectValue resolutionErrorPrototype,
            ProtosObjectValue bufferedReaderFactory,
            ProtosObjectValue bufferedWriterFactory,
            ProtosObjectValue vectorPrototype,
            ProtosObjectValue matrixPrototype,
            ProtosObjectValue rangePrototype,
            ProtosObjectValue invertedRangePrototype,
            ProtosObjectValue pathKernel) {
        // std:text/ansi receives the same facilities as the modules that mint their families.
        ProtosObjectValue styleFacility = ProtosSealedFamilyFacility.createFacility();
        ProtosObjectValue styledTextFacility = ProtosSealedFamilyFacility.createFacility();
        return Map.ofEntries(
                Map.entry(
                        ProtosModuleKey.module("std:network/ip_addresses"),
                        Map.of("IpAddress", ipAddressPrototype)),
                Map.entry(
                        ProtosModuleKey.module("std:network/ip_endpoints"),
                        Map.of("IpEndpoint", ipEndpointPrototype)),
                // The existing frozen private Path kernel; std:io/paths captures and removes it.
                Map.entry(
                        ProtosModuleKey.module("std:io/paths"),
                        Map.of("_pathKernel", pathKernel)),
                // The frozen private library bridge; std:io/files captures and removes it. It
                // holds no Filesystem and provisions no authority.
                Map.entry(
                        ProtosModuleKey.module("std:io/files"),
                        Map.of(
                                ProtosStandardFilesystemProtocol.LIBRARY_BRIDGE_SLOT,
                                ProtosStandardFilesystemProtocol.createLibraryBridge())),
                Map.entry(
                        ProtosPrelude.RESOLVERS_MODULE_KEY,
                        Map.of(
                                "Resolver", resolverPrototype,
                                "ResolutionError", resolutionErrorPrototype)),
                Map.entry(
                        ProtosModuleKey.module("std:io/buffered_reader"),
                        Map.of("BufferedReader", bufferedReaderFactory)),
                Map.entry(
                        ProtosModuleKey.module("std:io/buffered_writer"),
                        Map.of("BufferedWriter", bufferedWriterFactory)),
                Map.entry(
                        ProtosModuleKey.module("std:math/linear_algebra"),
                        Map.of("Vector", vectorPrototype, "Matrix", matrixPrototype)),
                // D235-B1-F: the compatibility module exports the exact Core Prelude identities.
                Map.entry(
                        ProtosModuleKey.module("std:collections/range"),
                        Map.of(
                                "Range", rangePrototype,
                                "InvertedRange", invertedRangePrototype)),
                Map.entry(
                        ProtosRegexUnicodeFacility.MODULE_KEY,
                        Map.of(
                                ProtosRegexUnicodeFacility.BOOTSTRAP_SLOT,
                                ProtosRegexUnicodeFacility.createFacility(),
                                ProtosRegexSemanticTransferFamily.BOOTSTRAP_SLOT,
                                REGEX_FAMILY.createFacility())),
                Map.entry(
                        ProtosLoggingFacility.EVENT_MODULE_KEY,
                        Map.of(
                                ProtosLoggingFacility.EVENT_BOOTSTRAP_SLOT,
                                ProtosLoggingFacility.createEventFacility())),
                Map.entry(
                        ProtosForeignInteropFacility.MODULE_KEY,
                        Map.of(
                                ProtosForeignInteropFacility.BOOTSTRAP_SLOT,
                                ProtosForeignInteropFacility.createFacility())),
                Map.entry(
                        ProtosMathFacility.MODULE_KEY,
                        Map.of(
                                ProtosMathFacility.BOOTSTRAP_SLOT,
                                ProtosMathFacility.createFacility())),
                Map.entry(
                        ProtosSealedFamilyFacility.STYLE_MODULE_KEY,
                        Map.of(
                                ProtosSealedFamilyFacility.STYLE_BOOTSTRAP_SLOT,
                                styleFacility)),
                Map.entry(
                        ProtosSealedFamilyFacility.STYLED_TEXT_MODULE_KEY,
                        Map.of(
                                ProtosSealedFamilyFacility.STYLED_TEXT_BOOTSTRAP_SLOT,
                                styledTextFacility)),
                Map.entry(
                        ProtosSealedFamilyFacility.ANSI_MODULE_KEY,
                        Map.of(
                                ProtosSealedFamilyFacility.STYLE_BOOTSTRAP_SLOT,
                                styleFacility,
                                ProtosSealedFamilyFacility.STYLED_TEXT_BOOTSTRAP_SLOT,
                                styledTextFacility)));
    }


    /**
     * The standard root Object is distribution-defined. An application bootstrap first makes its
     * Context's compiler frontend ready, which publishes the one root from the packaged trusted
     * Object if no Context did so before, and then requires the selected Core's {@code
     * Object.protos} to have the written tree of that standard Object, even when the root is
     * already frozen. Both happen before the global root publication monitor is acquired. The
     * private compiler Context itself bootstraps only the packaged trusted Core.
     */
    private static void requireStandardObject(Path coreDirectory) throws IOException {
        ProtosLanguageContext entered = ProtosLanguageContext.current();
        if (entered.isCompilerContextForRuntime()) {
            return;
        }
        entered.compilerFrontendForRuntime().requireCompatibleObject(coreDirectory);
    }

    /**
     * Publishes the root from the admitted prepared code of the distribution-defined standard
     * Object, never from the selected Core's own {@code Object.protos}, which is only compared
     * with it.
     */
    private void publishStandardRoot() {
        publishStandardRoot(
                () -> ProtosLanguageContext.current().preparedStandardObjectForRuntime());
    }

    /**
     * The single publication of the standard Object root. {@code objectCode} is obtained only at
     * the point where the executable code of {@code Object.protos} is required, and executed on
     * the private source activation of the publication; obtaining the code is separate from its
     * execution so a build-time producer can supply the same source compiled by itself.
     */
    void publishStandardRoot(Supplier<CallTarget> objectCode) {
        publishStandardRoot(objectCode, null);
    }

    /**
     * The same publication procedure, with an optional build-time
     * observation of its initial plans before physical detachment.
     * The observer is neither installed nor retained by the runtime.
     */
    void publishStandardRoot(
            Supplier<CallTarget> objectCode,
            java.util.function.Consumer<ProtosObjectValue> beforePublication) {
        Objects.requireNonNull(objectCode, "objectCode");
        ProtosObjectValue object = ProtosObjectValue.rootObject();
        synchronized (object) {
            if (object.isFrozen()) {
                validatePublishedRoot(object);
                return;
            }
            if (!object.isOpen()) {
                throw new IllegalStateException(
                        "standard Object root must be open during unpublished bootstrap construction");
            }

            ProtosStandardObjectProtocol.install();
            installSourceBackedObjectBehavior(objectCode);
            ProtosStandardHashSupport.installObjectHash();
            ProtosStandardFutureProtocol.installObjectFuture();
            ProtosParallelRuntime.installObjectParallel();

            validateRootSurface(object);
            /*
             * PLAT084-C: the unique Object root is visible to every Engine of this host. Before
             * that publication, every source-backed Closure reachable through its graph keeps
             * only its inert definition template; each language obtains its own executable
             * projection on actual invocation, so no Engine's physical code is globally retained.
             */
            for (String selector : SOURCE_BACKED_ROOT_SELECTORS) {
                requirePreparedObjectProjection(object, selector);
            }
            if (beforePublication != null) {
                beforePublication.accept(object);
            }
            publishSharedStandardGraph(object);
            validatePublishedRoot(object);
        }
    }

    private static void validateRootSurface(ProtosObjectValue object) {
        Set<String> expected =
                Set.of(
                        "call",
                        "construct",
                        "hasSlot",
                        "slotValue",
                        "and",
                        "or",
                        "ifTrue",
                        "ifFalse",
                        "ifTrueIfFalse",
                        "whileTrue",
                        "whileFalse",
                        "untilTrue",
                        "untilFalse",
                        "hash",
                        "future",
                        "parallel",
                        "parent",
                        "ensure",
                        "caseOf",
                        "init",
                        "==",
                        "match",
                        "createSlot",
                        "updateSlot");
        if (!object.localSlotsSnapshot().keySet().containsAll(expected)) {
            throw new IllegalStateException(
                    "standard Object root publication surface is incomplete");
        }
        if (object.hasLocalSlot("!=")) {
            throw new IllegalStateException(
                    "standard Object root must not publish an independent != protocol");
        }
        validateExistingSourceBackedClosure(object, "init");
        validateExistingSourceBackedClosure(object, "==");
        validateExistingSourceBackedClosure(object, "match");
        validateExistingSourceBackedClosure(object, "createSlot");
        validateExistingSourceBackedClosure(object, "updateSlot");
    }

    /** The source-backed standard Object behaviors, all detached at publication. */
    private static final List<String> SOURCE_BACKED_ROOT_SELECTORS =
            List.of("init", "==", "match", "ifNull", "ifNotNull", "createSlot", "updateSlot");

    private static void requirePreparedObjectProjection(ProtosObjectValue object, String selector) {
        ProtosClosureExecutionPlan plan =
                ((ProtosClosureValue) object.readLocalSlot(selector).orElseThrow())
                        .preparedExecutionPlanOrNullForRuntime();
        ProtosPreparedCode.Member member = plan == null ? null : plan.preparedMemberOrNull();
        if (member != null && member.code().objectProjectionOrNull(member) == null) {
            throw new IllegalStateException(
                    "standard Object." + selector + " has no prepared post-publication projection");
        }
    }

    private static void validatePublishedSourceBackedClosure(
            ProtosObjectValue object, String selector) {
        Object value = object.readLocalSlot(selector).orElse(null);
        if (!(value instanceof ProtosClosureValue closure)
                || !closure.hasSourceExecutableDefinitionForRuntime()
                || !closure.isPublishedWithoutPhysicalPlanForRuntime()
                || closure.preparedExecutionPlanOrNullForRuntime() != null) {
            throw new IllegalStateException(
                    "standard Object."
                            + selector
                            + " must be published with only its source definition template");
        }
    }

    private static void validatePublishedRoot(ProtosObjectValue object) {
        validateRootSurface(object);
        if (!object.isFrozen()) {
            throw new IllegalStateException("standard Object root was not published frozen");
        }
        for (String selector : SOURCE_BACKED_ROOT_SELECTORS) {
            validatePublishedSourceBackedClosure(object, selector);
        }
        /*
         * A lowered Boolean control site whose receiver is canonical true or
         * false runs the standard behavior internally; it relies on these
         * frozen selections, which ordinary dispatch reaches for any other
         * site. Never publish another behavior.
         */
        requireStandardBooleanSelection(object, "and",
                ProtosStandardBooleanProtocol.StructuredCallbackKind.AND);
        requireStandardBooleanSelection(object, "or",
                ProtosStandardBooleanProtocol.StructuredCallbackKind.OR);
        if (!ProtosStandardBooleanProtocol.isStandardNotSelection(
                object.readLocalSlot("not").orElse(null), object)) {
            throw new IllegalStateException(
                    "standard Object root must publish the standard not behavior");
        }
        for (String selector : java.util.List.of("whileTrue", "whileFalse", "untilTrue", "untilFalse")) {
            if (!ProtosStandardObjectProtocol.isStandardLoopSelection(
                    selector, object.readLocalSlot(selector).orElse(null), object)) {
                throw new IllegalStateException(
                        "standard Object root must publish the standard "
                                + selector
                                + " behavior");
            }
        }
        for (String selector : java.util.List.of("ifTrue", "ifFalse", "ifTrueIfFalse")) {
            if (!ProtosStandardBooleanProtocol.isStandardConditionalSelection(
                    selector, object.readLocalSlot(selector).orElse(null), object)) {
                throw new IllegalStateException(
                        "standard Object root must publish the standard "
                                + selector
                                + " behavior");
            }
        }
        if (!ProtosStandardObjectProtocol.isCanonicalStandardCallSelection(
                object.readLocalSlot("call").orElse(null), object)) {
            throw new IllegalStateException(
                    "standard Object root must publish the standard call behavior");
        }
        if (!ProtosStandardObjectProtocol.isCanonicalStandardConstructSelection(
                object.readLocalSlot("construct").orElse(null), object)) {
            throw new IllegalStateException(
                    "standard Object root must publish the standard construct behavior");
        }
        for (Object value : object.localSlotsSnapshot().values()) {
            if (!(value instanceof ProtosClosureValue closure) || !closure.isFrozen()) {
                throw new IllegalStateException(
                        "published standard Object behavior must be a frozen Closure");
            }
        }
    }

    private static void requireStandardBooleanSelection(
            ProtosObjectValue object,
            String selector,
            ProtosStandardBooleanProtocol.StructuredCallbackKind expected) {
        if (ProtosStandardBooleanProtocol.structuredCallbackKindForCanonicalSelection(
                        object.readLocalSlot(selector).orElse(null), object)
                != expected) {
            throw new IllegalStateException(
                    "standard Object root must publish the standard "
                            + selector
                            + " behavior");
        }
    }

    /**
     * Seals only the implementation-owned standard graph being published by Core bootstrap.
     *
     * <p>This is not the Protos {@code freeze()} operation made recursive. It is a bootstrap
     * publication walk over standard objects that are about to be physically shared. Closure
     * semantic captures are included because a frozen Closure must not retain mutable shared
     * Protos state behind its structural shell.
     */
    private static final List<String> EXECUTION_PROTOCOL_SOURCES =
            List.of("Execution", "ChildProcess", "ExitStatus", "ChildStdin", "ChildOutput");

    private static final Map<String, List<String>> EXECUTION_PROTOCOL_SELECTORS =
            Map.of(
                    "Execution", List.of("start"),
                    "ChildProcess", List.of("stdin", "stdout", "stderr", "wait", "terminate"),
                    "ExitStatus", List.of("exited", "exitCode", "signaled"),
                    "ChildStdin", List.of("write", "close"),
                    "ChildOutput", List.of("read", "close"));

    private static ProtosPrelude.ExecutionProtocols retainExecutionProtocols(
            ProtosObjectValue bootstrapContext) {
        Map<String, ProtosObjectValue> retained = new java.util.HashMap<>();
        for (String name : EXECUTION_PROTOCOL_SOURCES) {
            ProtosObjectValue prototype =
                    requirePrototype(bootstrapContext, name, ProtosObjectValue.rootObject());
            for (String selector : EXECUTION_PROTOCOL_SELECTORS.get(name)) {
                requireSourceBackedClosure(prototype, selector);
            }
            bootstrapContext.removeLocalSlot(name);
            prototype.freeze();
            retained.put(name, prototype);
        }
        return new ProtosPrelude.ExecutionProtocols(
                retained.get("Execution"),
                retained.get("ChildProcess"),
                retained.get("ExitStatus"),
                retained.get("ChildStdin"),
                retained.get("ChildOutput"));
    }

    private static void freezeSharedStandardGraph(Object... roots) {
        freezeStandardGraph(false, roots);
    }

    /**
     * Freezes the global standard Object graph and detaches the physical executable plan of every
     * prepared source-backed Closure reachable through it (see {@link #publishStandardRoot}).
     */
    private static void publishSharedStandardGraph(ProtosObjectValue root) {
        freezeStandardGraph(true, root);
    }

    private static void freezeStandardGraph(boolean detachExecutables, Object... roots) {
        Set<ProtosObjectValue> visited =
                Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<ProtosObjectValue> pending = new ArrayDeque<>();
        enqueueStandardObjects(pending, roots);
        while (!pending.isEmpty()) {
            ProtosObjectValue object = pending.removeFirst();
            if (!visited.add(object)) {
                continue;
            }
            enqueueStandardObjects(
                    pending, object.localSlotsSnapshot().values().toArray());
            if (object instanceof ProtosClosureValue closure) {
                if (detachExecutables
                        && closure.hasSourceDefinitionForRuntime()
                        && closure.preparedExecutionPlanOrNullForRuntime() != null
                        && !closure.hasNativeBody()) {
                    closure.detachExecutionPlanForGlobalPublicationForRuntime();
                }
                enqueueStandardObjects(
                        pending, closure.capturedLexicalContexts().toArray());
                enqueueStandardObjects(pending, closure.capturedReceiver());
                closure.methodHome().ifPresent(pending::addLast);
            }
            object.freeze();
        }
    }

    private static void validateFrozenStandardGraph(Object... roots) {
        Set<ProtosObjectValue> visited =
                Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<ProtosObjectValue> pending = new ArrayDeque<>();
        enqueueStandardObjects(pending, roots);
        while (!pending.isEmpty()) {
            ProtosObjectValue object = pending.removeFirst();
            if (!visited.add(object)) {
                continue;
            }
            if (!object.isFrozen()) {
                throw new IllegalStateException(
                        "Core published mutable standard object: " + object.getClass().getName());
            }
            enqueueStandardObjects(
                    pending, object.localSlotsSnapshot().values().toArray());
            if (object instanceof ProtosClosureValue closure) {
                enqueueStandardObjects(
                        pending, closure.capturedLexicalContexts().toArray());
                enqueueStandardObjects(pending, closure.capturedReceiver());
                closure.methodHome().ifPresent(pending::addLast);
            }
        }
    }

    private static void enqueueStandardObjects(
            ArrayDeque<ProtosObjectValue> pending, Object... values) {
        for (Object value : values) {
            if (value instanceof ProtosObjectValue object) {
                pending.addLast(object);
            }
        }
    }


    private static final String OBJECT_ARGUMENT_COUNT_ERROR = "_coreArgumentCountError";
    private static final String OBJECT_CREATE_LOCAL_SLOT_PRIMITIVE = "_coreCreateLocalSlot";
    private static final String OBJECT_UPDATE_LOCAL_SLOT_PRIMITIVE = "_coreUpdateLocalSlot";

    private void installSourceBackedObjectBehavior(Supplier<CallTarget> objectCode) {
        ProtosObjectValue sourceContext =
                new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosActivation sourceActivation =
                new ProtosActivation(sourceContext, List.of(), sourceContext);
        /*
         * D203/I105: Closure binding no longer rejects argument counts, so the
         * independent standard arities of init, ifNull and ifNotNull are checked
         * explicitly. Object.protos is loaded before Error exists and its lexical
         * context has no Error binding; this private helper signals the ordinary
         * fresh argument-count Error and stays in the frozen source context.
         */
        sourceContext.createLocalSlot(
                OBJECT_ARGUMENT_COUNT_ERROR,
                ProtosClosureValue.nativeClosure(
                        (activation, arguments) -> {
                            throw new ProtosSignalException(
                                    ProtosCoreErrors.newError(activation));
                        }));
        /*
         * The source-backed createSlot/updateSlot behaviors own their public
         * signature and pass their receiver explicitly; only the dynamic-name
         * structural mutation is native. Like the argument-count helper, these
         * primitives stay private to the frozen source context.
         */
        sourceContext.createLocalSlot(
                OBJECT_CREATE_LOCAL_SLOT_PRIMITIVE,
                ProtosClosureValue.nativeClosure(
                        ProtosStandardObjectProtocol::createLocalSlot));
        sourceContext.createLocalSlot(
                OBJECT_UPDATE_LOCAL_SLOT_PRIMITIVE,
                ProtosClosureValue.nativeClosure(
                        ProtosStandardObjectProtocol::updateLocalSlot));

        Objects.requireNonNull(objectCode.get(), "Object.protos code").call(sourceActivation);

        ProtosClosureValue init =
                requireSourceBackedClosure(sourceContext, "_coreObjectInit");
        ProtosClosureValue equals =
                requireSourceBackedClosure(sourceContext, "_coreObjectEquals");
        ProtosClosureValue match =
                requireSourceBackedClosure(sourceContext, "_coreObjectMatch");
        ProtosClosureValue ifNull =
                requireSourceBackedClosure(sourceContext, "ifNull");
        ProtosClosureValue ifNotNull =
                requireSourceBackedClosure(sourceContext, "ifNotNull");
        ProtosClosureValue createSlot =
                requireSourceBackedClosure(sourceContext, "_coreObjectCreateSlot");
        ProtosClosureValue updateSlot =
                requireSourceBackedClosure(sourceContext, "_coreObjectUpdateSlot");

        sourceContext.removeLocalSlot("_coreObjectInit");
        sourceContext.removeLocalSlot("_coreObjectEquals");
        sourceContext.removeLocalSlot("_coreObjectMatch");
        sourceContext.removeLocalSlot("ifNull");
        sourceContext.removeLocalSlot("ifNotNull");
        sourceContext.removeLocalSlot("_coreObjectCreateSlot");
        sourceContext.removeLocalSlot("_coreObjectUpdateSlot");
        if (!sourceContext.localSlotsSnapshot().keySet().equals(
                java.util.Set.of(
                        OBJECT_ARGUMENT_COUNT_ERROR,
                        OBJECT_CREATE_LOCAL_SLOT_PRIMITIVE,
                        OBJECT_UPDATE_LOCAL_SLOT_PRIMITIVE))) {
            throw new IllegalStateException(
                    "Core object source left unexpected bootstrap bindings");
        }
        sourceContext.freeze();

        ProtosObjectValue object = ProtosObjectValue.rootObject();
        synchronized (object) {
            validateExistingSourceBackedClosure(object, "init");
            validateExistingSourceBackedClosure(object, "==");
            validateExistingSourceBackedClosure(object, "match");
            validateExistingSourceBackedClosure(object, "ifNull");
            validateExistingSourceBackedClosure(object, "ifNotNull");
            validateExistingSourceBackedClosure(object, "createSlot");
            validateExistingSourceBackedClosure(object, "updateSlot");
            if (!object.hasLocalSlot("init")) {
                object.createLocalSlot("init", init);
            }
            if (!object.hasLocalSlot("==")) {
                object.createLocalSlot("==", equals);
            }
            if (!object.hasLocalSlot("match")) {
                object.createLocalSlot("match", match);
            }
            if (!object.hasLocalSlot("ifNull")) {
                object.createLocalSlot("ifNull", ifNull);
            }
            if (!object.hasLocalSlot("ifNotNull")) {
                object.createLocalSlot("ifNotNull", ifNotNull);
            }
            if (!object.hasLocalSlot("createSlot")) {
                object.createLocalSlot("createSlot", createSlot);
            }
            if (!object.hasLocalSlot("updateSlot")) {
                object.createLocalSlot("updateSlot", updateSlot);
            }
        }
    }

    private static ProtosClosureValue requireSourceBackedClosure(
            ProtosObjectValue sourceContext, String name) {
        Object value =
                sourceContext
                        .readLocalSlot(name)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core object source did not define "
                                                        + name));
        if (!(value instanceof ProtosClosureValue closure)
                || !closure.hasSourceExecutableDefinitionForRuntime()) {
            throw new IllegalStateException(
                    "Core " + name + " must be a source-backed Closure");
        }
        return closure;
    }

    private static void validateExistingSourceBackedClosure(
            ProtosObjectValue object, String selector) {
        Object existing = object.readLocalSlot(selector).orElse(null);
        if (existing == null) {
            return;
        }
        if (!(existing instanceof ProtosClosureValue closure)
                || !closure.hasSourceExecutableDefinitionForRuntime()) {
            throw new IllegalStateException(
                    "Core Object."
                            + selector
                            + " is not installed from distributable Core source");
        }
    }

    private static ProtosObjectValue requirePrototype(
            ProtosObjectValue bootstrapContext,
            String name,
            Object expectedParent) {
        Object binding =
                bootstrapContext
                        .readLocalSlot(name)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core bootstrap did not define " + name));
        if (!(binding instanceof ProtosObjectValue prototype)) {
            throw new IllegalStateException(
                    "Core " + name + " binding is not an ordinary object");
        }
        if (prototype.parent().orElse(null) != expectedParent) {
            throw new IllegalStateException(
                    "Core " + name + " prototype has the wrong delegation parent");
        }
        return prototype;
    }
}
