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

import com.guillermomolina.protos.runtime.*;
import com.guillermomolina.protos.runtime.callables.ProtosNativeClosureBody;
import java.util.*;

/**
 * Standard {@code std:io} BufferedReader/BufferedWriter factories and wrapper protocol surfaces.
 *
 * <p>Each factory is a frozen runtime-owned standard-module member (D167). It captures no
 * activation: every construction uses the caller's activation, so each wrapper is fresh and bound
 * to the caller's execution domain.
 */
public final class ProtosStandardBufferedByteIoProtocol {
    private ProtosStandardBufferedByteIoProtocol() {}

    /** Creates and installs the frozen std:io BufferedReader factory (D167). */
    public static ProtosObjectValue createReaderFactory(
            ProtosObjectValue bytesPrototype, ProtosActivation bootstrap) {
        return installReaderFactory(
                new ProtosObjectValue(ProtosObjectValue.rootObject()), bytesPrototype, bootstrap);
    }

    /** Creates and installs the frozen std:io BufferedWriter factory (D167). */
    public static ProtosObjectValue createWriterFactory(
            ProtosObjectValue bytesPrototype, ProtosActivation bootstrap) {
        return installWriterFactory(
                new ProtosObjectValue(ProtosObjectValue.rootObject()), bytesPrototype, bootstrap);
    }

    public static ProtosObjectValue installReaderFactory(
            ProtosObjectValue factory,
            ProtosObjectValue bytesPrototype,
            ProtosActivation bootstrap) {
        return installFactory(factory, bytesPrototype, bootstrap, true);
    }

    public static ProtosObjectValue installWriterFactory(
            ProtosObjectValue factory,
            ProtosObjectValue bytesPrototype,
            ProtosActivation bootstrap) {
        return installFactory(factory, bytesPrototype, bootstrap, false);
    }

    private static ProtosObjectValue installFactory(
            ProtosObjectValue factory,
            ProtosObjectValue bytesPrototype,
            ProtosActivation bootstrap,
            boolean reader) {
        Objects.requireNonNull(factory, "factory");
        Objects.requireNonNull(bytesPrototype, "bytesPrototype");
        Objects.requireNonNull(bootstrap, "bootstrap");
        if (factory.parent().orElse(null) != ProtosObjectValue.rootObject()) {
            throw new IllegalArgumentException(
                    "standard buffered byte factory must delegate directly to Object");
        }
        if (!factory.isOpen() || !factory.localSlotsSnapshot().isEmpty()) {
            throw new IllegalArgumentException(
                    "standard buffered byte factory must begin open and without local slots");
        }

        factory.createLocalSlot(
                "construct",
                ProtosClosureValue.nativeClosure(
                        reader ? ProtosBuiltinDeclaration.BUFFERED_BYTE_READER_CONSTRUCT
                                : ProtosBuiltinDeclaration.BUFFERED_BYTE_WRITER_CONSTRUCT,
                        (activation, args) ->
                                construct(
                                        activation,
                                        args,
                                        bytesPrototype,
                                        reader,
                                        false)));
        factory.createLocalSlot(
                "owning",
                ProtosClosureValue.nativeClosure(
                        reader ? ProtosBuiltinDeclaration.BUFFERED_BYTE_READER_OWNING
                                : ProtosBuiltinDeclaration.BUFFERED_BYTE_WRITER_OWNING,
                        (activation, args) ->
                                construct(
                                        activation,
                                        args,
                                        bytesPrototype,
                                        reader,
                                        true)));
        return factory.freeze();
    }
    private static Object construct(ProtosActivation a,List<?> args,ProtosObjectValue bp,boolean reader,boolean owning) {
        if(args.size()!=1 || !(args.get(0) instanceof ProtosObjectValue target) ||
                target.lookupSlot(reader?"read":"write").isEmpty() ||
                (owning && !hasResourceCloseCapability(target, a)))
            throw new ProtosSignalException(ProtosCoreErrors.newOccurrence(a,ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT));
        ProtosObjectValue wrapper=new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosBufferedByteIo io=reader?ProtosBufferedByteIo.reader(wrapper,target,bp,a,owning):ProtosBufferedByteIo.writer(wrapper,target,bp,a,owning);
        if(reader) wrapper.createLocalSlot("read",readerReadClosure(io,wrapper));
        else {
            wrapper.createLocalSlot("write",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BUFFERED_BYTE_IO_PROTOCOL_WRITE, (x,xs)->xs.size()==1&&x.receiver()==wrapper?io.write(x,xs.get(0)):invalid(x)));
            wrapper.createLocalSlot("flush",writerFlushClosure(io,wrapper));
        }
        wrapper.createLocalSlot(
                "close",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_BUFFERED_BYTE_IO_PROTOCOL_CLOSE,
                        (x,xs) ->
                                xs.isEmpty() && x.receiver() == wrapper
                                        ? io.closeForCPrimeRuntime(
                                                x,
                                                ProtosIoReleaseCPrimeExecution.planForEnteredContext())
                                        : invalid(x)));
        return wrapper;
    }
    private static ProtosClosureValue writerFlushClosure(
            ProtosBufferedByteIo io,
            ProtosObjectValue wrapper) {
        ProtosNativeClosureBody ordinary =
                (activation, supplied) ->
                        invokeWriterFlush(
                                io,
                                wrapper,
                                activation,
                                supplied,
                                false);
        ProtosNativeClosureBody cPrime =
                (activation, supplied) ->
                        invokeWriterFlush(
                                io,
                                wrapper,
                                activation,
                                supplied,
                                true);
        return ProtosClosureValue.suspensionCapableNativeClosure(ProtosBuiltinDeclaration.BUFFERED_BYTE_WRITER_FLUSH, ordinary, cPrime);
    }

    private static Object invokeWriterFlush(
            ProtosBufferedByteIo io,
            ProtosObjectValue wrapper,
            ProtosActivation activation,
            List<?> supplied,
            boolean cPrime) {
        if (!supplied.isEmpty() || activation.receiver() != wrapper) {
            return invalid(activation);
        }
        if (cPrime || ProtosLanguageContext.currentIfEnteredForRuntime() != null) {
            return io.flushForCPrimeRuntime(
                    activation,
                    ProtosBufferedByteWriterCPrimeExecution.planForEnteredContext());
        }
        return io.flush(activation);
    }

    private static ProtosClosureValue readerReadClosure(
            ProtosBufferedByteIo io,
            ProtosObjectValue wrapper) {
        ProtosNativeClosureBody ordinary =
                (activation, supplied) ->
                        invokeReaderRead(
                                io,
                                wrapper,
                                activation,
                                supplied,
                                false);
        ProtosNativeClosureBody cPrime =
                (activation, supplied) ->
                        invokeReaderRead(
                                io,
                                wrapper,
                                activation,
                                supplied,
                                true);
        return ProtosClosureValue.suspensionCapableNativeClosure(ProtosBuiltinDeclaration.BUFFERED_BYTE_READER_READ, ordinary, cPrime);
    }

    private static Object invokeReaderRead(
            ProtosBufferedByteIo io,
            ProtosObjectValue wrapper,
            ProtosActivation activation,
            List<?> supplied,
            boolean cPrime) {
        if (supplied.size() != 1 || activation.receiver() != wrapper) {
            return invalid(activation);
        }
        if (cPrime || ProtosLanguageContext.currentIfEnteredForRuntime() != null) {
            return io.readForCPrimeRuntime(
                    activation,
                    supplied.get(0),
                    ProtosBufferedByteReaderCPrimeExecution.planForEnteredContext());
        }
        return io.read(activation, supplied.get(0));
    }

    private static boolean hasResourceCloseCapability(
            ProtosObjectValue target, ProtosActivation activation) {
        return ProtosValueLookup.lookup(
                        target,
                        "close",
                        activation.prelude().orElseThrow())
                .filter(result -> result.home() != ProtosObjectValue.rootObject())
                .isPresent();
    }

    private static Object invalid(ProtosActivation a){
        ProtosFutureValue f=new ProtosFutureValue(a.prelude().orElseThrow().futurePrototype(),a.executionDomain());
        f.fail(ProtosCoreErrors.newOccurrence(a,ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT)); return f;
    }
}
