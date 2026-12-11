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

package com.guillermomolina.protos.runtime.io;

import com.guillermomolina.protos.runtime.ProtosObjectValue;
import java.util.Objects;

/**
 * Runtime representation marker for one host-provisioned Filesystem authority capability.
 *
 * <p>Core has no required Filesystem prelude binding and ordinary Protos code has no public
 * constructor for this authority. The marker exists only so runtime isolation/transfer machinery
 * can reject accidental copying of the live capability or of descendants whose delegation chain
 * carries that authority.
 */
public final class ProtosFilesystemValue extends ProtosObjectValue {
    /*
     * D241-B: the open flow of this one capability. It is bound exactly once while the host
     * constructs the capability, before guest code can reach it, and is consulted only by the
     * private Core open bridge. It is never a Protos slot and never shared through a registry.
     */
    private ProtosFilesystemOpenFlow openFlow;

    public ProtosFilesystemValue() {
        super(ProtosObjectValue.rootObject());
    }

    /**
     * Runtime-only, one-time binding of this capability's open flow during capability
     * construction. A second binding is rejected: an existing capability's flow is never replaced.
     */
    public synchronized void bindOpenFlowForRuntime(ProtosFilesystemOpenFlow flow) {
        Objects.requireNonNull(flow, "flow");
        if (openFlow != null) {
            throw new IllegalStateException("Filesystem open flow is already bound");
        }
        openFlow = flow;
    }

    /** Runtime-only read of the bound open flow; {@code null} when none was installed. */
    public synchronized ProtosFilesystemOpenFlow openFlowForRuntime() {
        return openFlow;
    }

    /**
     * The namespace and observation flows of this one capability, plus whether its backend can
     * satisfy the stronger {@code std:io/files} contracts: confined no-follow metadata, strict
     * existing-file reads and entry observation ({@code strictReads}), and exclusive directory and
     * file creation and confined removal ({@code mutations}). These are internal backend facts, not
     * guest permission flags. Writable authority is independent of those support levels.
     * Publication support additionally requires every bound private operation and explicit host
     * assurance for this grant. The backend identity is host-only and authenticates a staged File
     * against this exact capability's provider; it is never exposed in a guest slot.
     */
    public record LibraryBinding(
            ProtosFilesystemNamespaceMutationFlow namespaceFlow,
            ProtosFilesystemTreeObservationFlow observationFlow,
            boolean strictReads,
            boolean mutations,
            boolean writableAuthority,
            boolean supportsPublication,
            Object backendIdentity) {
        public LibraryBinding(
                ProtosFilesystemNamespaceMutationFlow namespaceFlow,
                ProtosFilesystemTreeObservationFlow observationFlow,
                boolean strictReads,
                boolean mutations) {
            this(namespaceFlow, observationFlow, strictReads, mutations, false, false, null);
        }

        public LibraryBinding {
            Objects.requireNonNull(namespaceFlow, "namespaceFlow");
            Objects.requireNonNull(observationFlow, "observationFlow");
            if (mutations && !strictReads) {
                throw new IllegalArgumentException("library mutations require strict reads");
            }
            if (supportsPublication && !writableAuthority) {
                throw new IllegalArgumentException("publication requires writable authority");
            }
        }
    }

    /*
     * The library binding of this one capability, bound once with the open flow during capability
     * construction and consulted only by the private std:io/files bridge.
     */
    private LibraryBinding libraryBinding;

    /** Runtime-only, one-time binding of this capability's library flows. */
    public synchronized void bindLibraryForRuntime(LibraryBinding binding) {
        Objects.requireNonNull(binding, "binding");
        if (libraryBinding != null) {
            throw new IllegalStateException("Filesystem library binding is already bound");
        }
        libraryBinding = binding;
    }

    /** Runtime-only read of the library binding; {@code null} when none was installed. */
    public synchronized LibraryBinding libraryBindingForRuntime() {
        return libraryBinding;
    }
}
