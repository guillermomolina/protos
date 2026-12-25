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

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosCoreErrors;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosProcessCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Public standard Process capability selector bridge.
 *
 * <p>The Process prototype identity is source-backed and carries no authority. Java retains one
 * audited Closure-construction helper for the eight runtime/capability accessors and the exit code
 * selection because each operation must validate an actual represented Process capability and
 * synchronously observe or record Process state. None performs host discovery or waiting.
 */
public final class ProtosStandardProcessProtocol {
    private enum Accessor {
        ARGS("args", ProtosBuiltinDeclaration.PROCESS_ARGS),
        ENVIRONMENT("environment", ProtosBuiltinDeclaration.PROCESS_ENVIRONMENT),
        STDIN("stdin", ProtosBuiltinDeclaration.PROCESS_STDIN),
        STDIN_ENCODING("stdinEncoding", ProtosBuiltinDeclaration.PROCESS_STDIN_ENCODING),
        STDOUT("stdout", ProtosBuiltinDeclaration.PROCESS_STDOUT),
        STDOUT_ENCODING("stdoutEncoding", ProtosBuiltinDeclaration.PROCESS_STDOUT_ENCODING),
        STDERR("stderr", ProtosBuiltinDeclaration.PROCESS_STDERR),
        STDERR_ENCODING("stderrEncoding", ProtosBuiltinDeclaration.PROCESS_STDERR_ENCODING),
        SET_EXIT_CODE("setExitCode", ProtosBuiltinDeclaration.PROCESS_SET_EXIT_CODE);

        private final ProtosBuiltinDeclaration declaration;

        private final String selector;

        Accessor(String selector, ProtosBuiltinDeclaration declaration) {
            this.selector = selector;
            this.declaration = declaration;
        }
    }

    private ProtosStandardProcessProtocol() {}

    public static void install(ProtosObjectValue processPrototype) {
        Objects.requireNonNull(processPrototype, "processPrototype");
        for (Accessor accessor : Accessor.values()) {
            if (processPrototype.hasLocalSlot(accessor.selector)) {
                throw new IllegalStateException(
                        "standard Process already defines local " + accessor.selector);
            }
            processPrototype.createLocalSlot(
                    accessor.selector, accessorClosure(accessor));
        }
        processPrototype.freeze();
    }

    private static ProtosClosureValue accessorClosure(Accessor accessor) {
        return ProtosClosureValue.nativeClosure(
                accessor.declaration,
                (activation, supplied) -> {
                    if (supplied.size() != (accessor == Accessor.SET_EXIT_CODE ? 1 : 0)) {
                        throw error(activation);
                    }
                    ProtosProcessRuntime process = requireProcess(activation);
                    /*
                     * Linearize the synchronous accessor against Process termination. Every
                     * underlying bootstrap accessor is synchronized on the same runtime object,
                     * so the reentrant monitor makes the complete public observation happen
                     * wholly before or wholly after the RUNNING -> TERMINATING cutover.
                     */
                    synchronized (process) {
                        if (process.lifecycleState()
                                != ProtosProcessRuntime.LifecycleState.RUNNING) {
                            throw error(activation);
                        }
                        try {
                            return switch (accessor) {
                                case ARGS ->
                                        newFrozenArguments(
                                                requireAvailable(
                                                        process.argumentsSnapshotForRuntime(),
                                                        activation),
                                                activation);
                                case ENVIRONMENT ->
                                        requireAvailable(
                                                process.environmentSnapshotForRuntime(),
                                                activation);
                                case STDIN ->
                                        requireAvailable(
                                                process.stdinForRuntime(),
                                                activation);
                                case STDIN_ENCODING ->
                                        requireAvailableEncoding(
                                                process.stdinEncodingStateForRuntime(),
                                                process.stdinEncodingForRuntime(),
                                                activation);
                                case STDOUT ->
                                        requireAvailable(
                                                process.stdoutForRuntime(),
                                                activation);
                                case STDOUT_ENCODING ->
                                        requireAvailableEncoding(
                                                process.stdoutEncodingStateForRuntime(),
                                                process.stdoutEncodingForRuntime(),
                                                activation);
                                case STDERR ->
                                        requireAvailable(
                                                process.stderrForRuntime(),
                                                activation);
                                case STDERR_ENCODING ->
                                        requireAvailableEncoding(
                                                process.stderrEncodingStateForRuntime(),
                                                process.stderrEncodingForRuntime(),
                                                activation);
                                case SET_EXIT_CODE -> {
                                    Object code = supplied.get(0);
                                    if (!ProtosNumericValueSupport.isUnsignedIntegerWithin(code, 8)) {
                                        throw error(activation);
                                    }
                                    process.setExitCodeForRuntime(
                                            activation.executionDomain(),
                                            ProtosNumericValueSupport.exactInt(code));
                                    yield ProtosNullValue.INSTANCE;
                                }
                            };
                        } catch (IllegalStateException invalidState) {
                            throw error(activation);
                        }
                    }
                });
    }

    private static ProtosProcessRuntime requireProcess(
            ProtosActivation activation) {
        if (!(activation.receiver() instanceof ProtosProcessCapabilityValue capability)) {
            throw error(activation);
        }
        return capability.processForRuntime();
    }

    private static <T> T requireAvailable(
            Optional<T> value, ProtosActivation activation) {
        return value.orElseThrow(() -> error(activation));
    }

    /**
     * Materializes the stable argument Strings as an ordinary Array owned by the calling Actor's
     * prelude and freezes it before exposure. All portable elements are Strings, so shallow
     * freezing is sufficient. No identity relation is promised between separate acquisitions.
     */
    private static Object newFrozenArguments(
            List<ProtosStringValue> arguments, ProtosActivation activation) {
        return activation.prelude().orElseThrow(() -> error(activation)).newFrozenArray(arguments);
    }

    private static Object requireAvailableEncoding(
            ProtosProcessRuntime.StandardStreamEncodingState state,
            Optional<?> value,
            ProtosActivation activation) {
        if (state != ProtosProcessRuntime.StandardStreamEncodingState.AVAILABLE) {
            throw error(activation);
        }
        return requireAvailable(value, activation);
    }

    private static ProtosSignalException error(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
