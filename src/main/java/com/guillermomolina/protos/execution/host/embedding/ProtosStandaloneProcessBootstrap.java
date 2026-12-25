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
import com.guillermomolina.protos.runtime.ProtosEncodingValue;
import com.guillermomolina.protos.runtime.ProtosEnvironmentValue;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.io.ProtosHostPathsValue;
import com.guillermomolina.protos.runtime.ProtosNetworkCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosMapValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosResolverCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosEntropyCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosClockCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosTimingCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.guillermomolina.protos.runtime.ProtosProcessRuntime;
import com.guillermomolina.protos.runtime.ProtosProcessStandardStreamBinding;
import java.util.List;
import java.util.Objects;

/**
 * Host-neutral assembly of one standalone Process bootstrap before entry-source execution.
 *
 * <p>This class does not discover host facilities. The launcher supplies already-captured
 * application arguments and Environment entries/name-domain, independently optional standard byte
 * backends with their host-selected Encoding descriptors, plus independently optional already-
 * provisioned default Filesystem and Network capabilities. The resulting non-importable entry
 * activation receives the exact
 * E2 bootstrap-local authority model before its first source expression.
 */
public final class ProtosStandaloneProcessBootstrap {
    private ProtosStandaloneProcessBootstrap() {}

    public record Result(ProtosProcessRuntime process, ProtosActivation activation) {
        public Result {
            Objects.requireNonNull(process, "process");
            Objects.requireNonNull(activation, "activation");
        }
    }

    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                null);
    }

    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                null);
    }

    /**
     * As the Network overload, additionally forwarding an optional explicit D223-A1 Resolver
     * grant. The grant is never derived from {@code defaultNetwork}; null leaves the initial
     * {@code resolver} slot absent. The grant is bound to the created Process incarnation before
     * the initial module can run and is retired by that incarnation's termination, or here when
     * bootstrap fails after binding.
     *
     * @throws IllegalArgumentException when {@code defaultResolver} is already granted to a
     *     Process or retired
     */
    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                defaultResolver,
                null);
    }

    /**
     * D243-C complete standalone bootstrap with independent, optional
     * Resolver and Entropy grants.
     */
    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                defaultResolver,
                defaultEntropy,
                null);
    }

    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy,
            ProtosClockCapabilityValue defaultClock) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                defaultResolver,
                defaultEntropy,
                defaultClock,
                null);
    }

    /**
     * Canonical standalone bootstrap additionally carrying an optional external execution grant,
     * bound to the new Process before the initial RootActor Activation exists.
     */
    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy,
            ProtosClockCapabilityValue defaultClock,
            ProtosExternalExecutionCapabilityValue defaultExecution) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                defaultResolver,
                defaultEntropy,
                defaultClock,
                defaultExecution,
                null);
    }

    /**
     * Canonical standalone bootstrap additionally carrying an optional Timing grant, bound to the
     * new Process before the initial RootActor Activation exists.
     */
    public static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy,
            ProtosClockCapabilityValue defaultClock,
            ProtosExternalExecutionCapabilityValue defaultExecution,
            ProtosTimingCapabilityValue defaultTiming) {
        return create(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                defaultResolver,
                defaultEntropy,
                defaultClock,
                defaultExecution,
                defaultTiming,
                null);
    }

    /** As the overload without it, with an optional {@code hostPaths} grant. */
    static Result create(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy,
            ProtosClockCapabilityValue defaultClock,
            ProtosExternalExecutionCapabilityValue defaultExecution,
            ProtosTimingCapabilityValue defaultTiming,
            ProtosHostPathsValue defaultHostPaths) {
        return createInternal(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                null,
                defaultResolver,
                defaultEntropy, defaultClock, defaultExecution, defaultTiming,
                defaultHostPaths);
    }

    static Result createWithRootResources(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosMapValue rootResources) {
        Objects.requireNonNull(rootResources, "rootResources");
        return createInternal(
                prelude,
                applicationArguments,
                environmentNameDomain,
                environmentEntries,
                stdinBackend,
                stdoutBackend,
                stderrBackend,
                stdinEncoding,
                stdoutEncoding,
                stderrEncoding,
                defaultFilesystem,
                defaultNetwork,
                rootResources,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private static Result createInternal(
            ProtosPrelude prelude,
            List<String> applicationArguments,
            ProtosEnvironmentValue.NativeNameDomain environmentNameDomain,
            List<ProtosEnvironmentValue.NativeEntry> environmentEntries,
            ProtosProcessStandardStreamBinding.ReadableBackend stdinBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stdoutBackend,
            ProtosProcessStandardStreamBinding.WritableBackend stderrBackend,
            ProtosEncodingValue stdinEncoding,
            ProtosEncodingValue stdoutEncoding,
            ProtosEncodingValue stderrEncoding,
            ProtosFilesystemValue defaultFilesystem,
            ProtosNetworkCapabilityValue defaultNetwork,
            ProtosMapValue rootResources,
            ProtosResolverCapabilityValue defaultResolver,
            ProtosEntropyCapabilityValue defaultEntropy,
            ProtosClockCapabilityValue defaultClock,
            ProtosExternalExecutionCapabilityValue defaultExecution,
            ProtosTimingCapabilityValue defaultTiming,
            ProtosHostPathsValue defaultHostPaths) {
        ProtosProcessRuntime process;
        try {
            Objects.requireNonNull(prelude, "prelude");
            Objects.requireNonNull(applicationArguments, "applicationArguments");
            Objects.requireNonNull(environmentNameDomain, "environmentNameDomain");
            Objects.requireNonNull(environmentEntries, "environmentEntries");
            if (defaultClock != null
                    && defaultClock.representedDelegationParent(prelude) != prelude.clockPrototypeForRuntime()) {
                throw new IllegalArgumentException("Clock grant belongs to another Prelude");
            }
            if (defaultTiming != null
                    && (!prelude.retainsTimingPrototypeForRuntime()
                            || defaultTiming.parent().orElse(null) != prelude.timingPrototypeForRuntime()
                            || !defaultTiming.rootGrantForRuntime())) {
                throw new IllegalArgumentException("Timing grant belongs to another Prelude");
            }
            process = new ProtosProcessRuntime(prelude.actorRefPrototypeForRuntime(),
                    defaultFilesystem, defaultNetwork, rootResources, defaultResolver,
                    defaultEntropy, defaultClock, defaultExecution, defaultTiming);
        } catch (RuntimeException | Error failure) {
            // A failed rebind must not revoke a grant already owned by another Process.
            if (defaultExecution != null && defaultExecution.ownerForRuntime().isEmpty()) {
                defaultExecution.retireForRuntime();
            }
            if (defaultClock != null && defaultClock.ownerForRuntime().isEmpty()) {
                defaultClock.retireForRuntime();
            }
            if (defaultTiming != null && defaultTiming.ownerForRuntime().isEmpty()) {
                defaultTiming.retireForRuntime();
            }
            if (defaultEntropy != null && defaultEntropy.ownerForRuntime().isEmpty()) {
                try {
                    defaultEntropy.retireForRuntime();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            if (defaultResolver != null && defaultResolver.ownerForRuntime().isEmpty()) {
                try {
                    defaultResolver.retireForRuntime();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }

        // The Resolver grant is now owned by this incarnation. If bootstrap fails before the
        // initial Activation escapes, retire it so no unowned live backend survives; the Process
        // lifecycle and every other grant are left exactly as before.
        try {
            if (defaultHostPaths != null) {
                process.establishHostPathsForRuntime(defaultHostPaths);
            }
            process.establishArgumentsForRuntime(List.copyOf(applicationArguments));
            process.establishEnvironmentForRuntime(
                    ProtosStandardEnvironmentProtocol.createPrototype(),
                    environmentNameDomain,
                    List.copyOf(environmentEntries));
            process.establishStandardStreamsForRuntime(
                    ProtosStandardProcessStreamProtocol.createReadablePrototype(),
                    ProtosStandardProcessStreamProtocol.createWritablePrototype(),
                    prelude.bytesPrototypeForRuntime(),
                    stdinBackend,
                    stdoutBackend,
                    stderrBackend);
            process.establishStandardStreamEncodingsForRuntime(
                    stdinEncoding,
                    stdoutEncoding,
                    stderrEncoding);

            return new Result(
                    process,
                    ProtosActorBootstrap.newStandaloneInitialActivation(
                            process, prelude));
        } catch (RuntimeException | Error failure) {
            // No guest code ran, so no child exists; only launch authority is withdrawn.
            process.retireExecutionForRuntime();
            process.retireClockForRuntime();
            process.retireTimingForRuntime();
            try {
                process.retireResolverForRuntime();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            try {
                process.retireEntropyForRuntime();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }
}
