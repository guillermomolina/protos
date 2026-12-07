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
package com.guillermomolina.protos.cli;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.util.Objects;

/** D126 invocation-scoped host registry for Test Tool corpus/source authority. */
final class ProtosTestCorpusRegistry {
    static final String REGISTRY_SLOT = "testCorpusBindings";

    private ProtosTestCorpusRegistry() {}

    static void install(ProtosActivation activation) {
        Objects.requireNonNull(activation, "activation");
        if (activation.context().hasLocalSlot(REGISTRY_SLOT)) {
            throw new IllegalStateException("Test Tool corpus registry already installed");
        }

        ProtosObjectValue registry = new ProtosObjectValue(ProtosObjectValue.rootObject());

        addBinding(registry, activation, "protos/corpus/conformance", "manifest", "filesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/process-snapshot",
                "manifest",
                "processSnapshotFilesystem");
        addBinding(registry, activation, "protos/corpus/actor", "manifest", "actorFilesystem");
        addBinding(registry, activation, "protos/corpus/group", "manifest", "groupFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-toml",
                "package-toml",
                "packageTomlFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/uri",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/csv",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/cli",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/math/integer",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/math/linear-algebra",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/crypto/sha256",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/ffi",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/crypto/hmac_sha256",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/text/base64url",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/crypto/password",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/auth/jwt",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/network/ip-addresses",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/network/ip-endpoints",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/network/resolvers",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/semver",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/datetime",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/regex",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/logging",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/http",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/tls",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/library/terminal",
                "repository-explicit",
                "libraryFilesystem");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/version",
                "case-outcomes",
                "packageToolVersionFilesystem",
                "protos/package-tool/version");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/lock",
                "case-outcomes",
                "packageToolLockFilesystem",
                "protos/package-tool/lock");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/resolution-input",
                "case-outcomes",
                "packageToolResolutionInputFilesystem",
                "protos/package-tool/resolution-input");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/content-identity",
                "project-tree",
                "packageToolContentIdentityFilesystem",
                "protos/package-tool/content-identity");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/resolution-input-lock",
                "project-tree",
                "packageToolResolutionInputLockFilesystem",
                "protos/package-tool/resolution-input-lock");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/resolution-root",
                "project-tree",
                "packageToolResolutionRootFilesystem",
                "protos/package-tool/resolution-root");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/execution-plan",
                "project-tree",
                "packageToolExecutionPlanFilesystem",
                "protos/package-tool/execution-plan");
        addBinding(
                registry,
                activation,
                "protos/corpus/package-tool/project-projection",
                "project-tree",
                "packageToolProjectProjectionFilesystem",
                "protos/package-tool/project-projection");

        registry.freeze();
        activation.context().createLocalSlot(REGISTRY_SLOT, registry);
    }

    /** Plan-loading identity of an explicitly selected external project corpus. */
    static final String PROJECT_PLAN_LOADER = "project";

    /**
     * The registry of one explicitly selected external project invocation, in the same frozen
     * binding representation as the repository registry: exactly the validated project corpus,
     * its read-only planning Filesystem and its plan-loading identity. It is never installed as a
     * bootstrap slot and never contains repository corpora.
     */
    static ProtosObjectValue projectRegistry(String corpusId, ProtosFilesystemValue filesystem) {
        Objects.requireNonNull(corpusId, "corpusId");
        Objects.requireNonNull(filesystem, "filesystem");
        ProtosObjectValue registry = new ProtosObjectValue(ProtosObjectValue.rootObject());
        ProtosObjectValue binding = new ProtosObjectValue(ProtosObjectValue.rootObject());
        binding.createLocalSlot("filesystem", filesystem);
        binding.createLocalSlot("planLoader", new ProtosStringValue(PROJECT_PLAN_LOADER));
        binding.freeze();
        registry.createLocalSlot(corpusId, binding);
        registry.freeze();
        return registry;
    }

    private static void addBinding(
            ProtosObjectValue registry,
            ProtosActivation activation,
            String corpusId,
            String planLoader,
            String filesystemSlot) {
        addBinding(registry, activation, corpusId, planLoader, filesystemSlot, null);
    }

    /**
     * D132/D133: namespaced corpus bindings additionally carry the explicit
     * logical case namespace supplied by the corpus/TestPlan authority.
     * Non-namespaced loaders pass {@code null}.
     */
    private static void addBinding(
            ProtosObjectValue registry,
            ProtosActivation activation,
            String corpusId,
            String planLoader,
            String filesystemSlot,
            String caseNamespace) {
        if (registry.hasLocalSlot(corpusId)) {
            throw new IllegalStateException("duplicate Test Tool corpus binding: " + corpusId);
        }

        Object filesystem = requiredSlot(activation, filesystemSlot);
        if (!(filesystem instanceof ProtosFilesystemValue)) {
            throw new IllegalStateException(
                    "Test Tool corpus binding "
                            + corpusId
                            + " requires Filesystem capability in slot "
                            + filesystemSlot);
        }

        ProtosObjectValue binding = new ProtosObjectValue(ProtosObjectValue.rootObject());
        binding.createLocalSlot("filesystem", filesystem);
        binding.createLocalSlot("planLoader", new ProtosStringValue(planLoader));
        if (caseNamespace != null) {
            binding.createLocalSlot("caseNamespace", new ProtosStringValue(caseNamespace));
        }
        binding.freeze();
        registry.createLocalSlot(corpusId, binding);
    }

    private static Object requiredSlot(ProtosActivation activation, String slotName) {
        return activation
                .context()
                .readLocalSlot(slotName)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "missing Test Tool corpus binding facility: " + slotName));
    }
}
