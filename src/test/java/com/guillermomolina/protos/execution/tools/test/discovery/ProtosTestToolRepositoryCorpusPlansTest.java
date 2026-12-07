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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class ProtosTestToolRepositoryCorpusPlansTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path STANDARD_LIBRARY = Path.of("protos", "lib");
    private static final Path TOOL_ROOT = Path.of("protos", "tools", "test");

    @Test
    void repositoryOwnershipSuiteRunsThroughExistingToolHarness() throws Exception {
        String source = java.nio.file.Files.readString(
                Path.of("protos/tests/tooling/discovery/repository-test-ownership.protos"));
        ProtosExecutionOutcome outcome = execute(source + "\ntests.each((test) => test())\ntrue\n");
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
        assertEquals(true, outcome.value());
    }

    @Test
    void ordinaryLibraryPlansHaveExactExplicitMembership() throws Exception {
        assertPlan("protos/corpus/library/ffi", 1, "ffi/declarations-and-denial.protos", "ffi/declarations-and-denial.protos");
        assertPlan("protos/corpus/library/uri", 3, "uri/parse.protos", "uri/resolve.protos");
        assertPlan("protos/corpus/library/csv", 5, "csv/parse.protos", "csv/integration-and-scale.protos");
        assertPlan("protos/corpus/library/cli", 5, "cli/specification-and-result.protos", "cli/closure.protos");
        assertPlan("protos/corpus/library/math/integer", 4, "math/integer/gcd-lcm.protos", "math/integer/integrated-closure.protos");
        assertPlan("protos/corpus/library/math/linear-algebra", 4, "math/linear-algebra/construction-and-indexing.protos", "math/linear-algebra/traversal.protos");
        assertPlan("protos/corpus/library/crypto/sha256", 2, "crypto/sha256/vectors-and-boundaries.protos", "crypto/sha256/ownership-and-domain.protos");
        assertPlan("protos/corpus/library/crypto/hmac_sha256", 3, "crypto/hmac_sha256/vectors-and-boundaries.protos", "crypto/hmac_sha256/invalid-inputs-and-private-boundary.protos");
        assertPlan(
                "protos/corpus/library/text/base64url",
                2,
                "text/base64url/vectors-and-canonicality.protos",
                "text/base64url/domain-and-roundtrip.protos");
        assertPlan(
                "protos/corpus/library/auth/jwt",
                4,
                "auth/jwt/issue-and-interoperability.protos",
                "auth/jwt/identity-and-actor-boundaries.protos");
        assertPlan("protos/corpus/library/network/ip-addresses", 3, "network/ip-addresses/surface.protos", "network/ip-addresses/validation.protos");
        assertPlan("protos/corpus/library/network/ip-endpoints", 1, "network/ip-endpoints/parse-format-and-validation.protos", "network/ip-endpoints/parse-format-and-validation.protos");
        assertPlan("protos/corpus/library/network/resolvers", 4, "network/resolvers/surface.protos", "network/resolvers/lifecycle.protos");
        assertPlan("protos/corpus/library/semver", 4, "semver/parse.protos", "semver/equality.protos");
        assertPlan("protos/corpus/library/datetime", 10, "datetime/construction.protos", "datetime/rfc3339.protos");
        assertPlan("protos/corpus/library/regex", 13, "regex/compile.protos", "regex/split.protos");
        assertPlan("protos/corpus/library/logging", 8, "logging/levels.protos", "logging/sinks.protos");
        assertPlan("protos/corpus/library/http", 18, "http/request-head.protos", "http/url-client-admission.protos");
        assertPlan("protos/corpus/library/tls", 3, "tls/client-admission.protos", "tls/identity.protos");
        assertPlan("protos/corpus/library/terminal", 1, "terminal/ImportContractTest.protos", "terminal/ImportContractTest.protos");
    }

    @Test
    void csvAndShaCasesRemainOrderedAndAreSuiteNative() throws Exception {
        assertEquals("csv/row-parser.protos", path("protos/corpus/library/csv", 2));
        assertEquals("csv/text-adapter.protos", path("protos/corpus/library/csv", 3));
        assertEquals("csv/integration-and-scale.protos", path("protos/corpus/library/csv", 4));
        assertEquals(
                "crypto/sha256/ownership-and-domain.protos",
                path("protos/corpus/library/crypto/sha256", 1));

        assertEquals("suite-native", expectation("protos/corpus/library/csv", 2));
        assertEquals("suite-native", expectation("protos/corpus/library/csv", 3));
        assertEquals("suite-native", expectation("protos/corpus/library/csv", 4));
        assertEquals("suite-native", expectation("protos/corpus/library/crypto/sha256", 1));
    }

    @Test
    void hmacSha256CasesRemainExplicitOrderedAndSuiteNative() throws Exception {
        String corpus = "protos/corpus/library/crypto/hmac_sha256";
        String[] expected = {
            "crypto/hmac_sha256/vectors-and-boundaries.protos",
            "crypto/hmac_sha256/verification-and-ownership.protos",
            "crypto/hmac_sha256/invalid-inputs-and-private-boundary.protos"
        };
        for (int index = 0; index < expected.length; index++) {
            assertEquals(expected[index], path(corpus, index));
            assertEquals("suite-native", expectation(corpus, index));
        }
    }

    @Test
    void base64urlAndJwtCasesRemainExplicitOrderedAndSuiteNative()
            throws Exception {
        String base64 = "protos/corpus/library/text/base64url";
        String[] base64Paths = {
            "text/base64url/vectors-and-canonicality.protos",
            "text/base64url/domain-and-roundtrip.protos"
        };

        for (int index = 0; index < base64Paths.length; index++) {
            assertEquals(base64Paths[index], path(base64, index));
            assertEquals("suite-native", expectation(base64, index));
        }

        String jwt = "protos/corpus/library/auth/jwt";
        String[] jwtPaths = {
            "auth/jwt/issue-and-interoperability.protos",
            "auth/jwt/verify-negative-security.protos",
            "auth/jwt/claims-time-and-limits.protos",
            "auth/jwt/identity-and-actor-boundaries.protos"
        };

        for (int index = 0; index < jwtPaths.length; index++) {
            assertEquals(jwtPaths[index], path(jwt, index));
            assertEquals("suite-native", expectation(jwt, index));
        }
    }

    @Test
    void linearAlgebraCasesRemainOrderedAndAreSuiteNative() throws Exception {
        String corpus = "protos/corpus/library/math/linear-algebra";
        String[] paths = {
            "math/linear-algebra/construction-and-indexing.protos",
            "math/linear-algebra/algebra-and-reductions.protos",
            "math/linear-algebra/identity-and-state.protos",
            "math/linear-algebra/traversal.protos"
        };
        for (int index = 0; index < paths.length; index++) {
            assertEquals(paths[index], path(corpus, index));
            assertEquals("suite-native", expectation(corpus, index));
        }
    }

    @Test
    void loggingCasesRemainOrderedAndAreSuiteNative() throws Exception {
        String corpus = "protos/corpus/library/logging";
        String[] paths = {
            "logging/levels.protos",
            "logging/events.protos",
            "logging/logger.protos",
            "logging/recognition.protos",
            "logging/text-formatter.protos",
            "logging/colored-formatter.protos",
            "logging/json-formatter.protos",
            "logging/sinks.protos"
        };
        for (int index = 0; index < paths.length; index++) {
            assertEquals(paths[index], path(corpus, index));
            assertEquals("suite-native", expectation(corpus, index));
        }
    }

    @Test
    void httpCasesRemainOrderedAndAreSuiteNative() throws Exception {
        String corpus = "protos/corpus/library/http";
        String[] paths = {
            "http/request-head.protos",
            "http/response-head.protos",
            "http/request-body.protos",
            "http/server-admission.protos",
            "http/server-request.protos",
            "http/server-response.protos",
            "http/server-lifecycle.protos",
            "http/host-construction.protos",
            "http/host-connection.protos",
            "http/host-lifecycle.protos",
            "http/client-admission.protos",
            "http/client-request.protos",
            "http/client-response-head.protos",
            "http/client-response-body.protos",
            "http/client-lifecycle.protos",
            "http/router-routes.protos",
            "http/router-targets.protos",
            "http/url-client-admission.protos"
        };
        for (int index = 0; index < paths.length; index++) {
            assertEquals(paths[index], path(corpus, index));
            assertEquals("suite-native", expectation(corpus, index));
        }
    }

    @Test
    void resolverCasesCoverEveryCorpusSourceInOrderAndAreSuiteNative() throws Exception {
        String corpus = "protos/corpus/library/network/resolvers";
        String[] paths = {
            "network/resolvers/surface.protos",
            "network/resolvers/admission.protos",
            "network/resolvers/results.protos",
            "network/resolvers/lifecycle.protos"
        };
        for (int index = 0; index < paths.length; index++) {
            assertEquals(paths[index], path(corpus, index));
            assertEquals("suite-native", expectation(corpus, index));
        }
        // A source added to the directory without a plan entry would never be discovered.
        // Focal regression; ProtosTestToolRepositoryCompletenessTest guards every corpus.
        try (java.util.stream.Stream<Path> sources =
                java.nio.file.Files.list(Path.of("protos", "tests", "library", "network", "resolvers"))) {
            assertEquals(
                    java.util.Set.of(paths),
                    sources.map(source -> "network/resolvers/" + source.getFileName())
                            .collect(java.util.stream.Collectors.toSet()));
        }
    }

    @Test
    void unknownCorpusFailsClosed() throws Exception {
        ProtosExecutionOutcome outcome =
                execute(
                        "Plans: import(\"./RepositoryCorpusPlans.protos\")\n"
                                + "Plans.load(\"protos/corpus/library/unknown\")");
        assertEquals(ProtosExecutionOutcome.State.FAILED, outcome.state());
    }

    private static void assertPlan(
            String corpusId, int count, String firstPath, String lastPath) throws Exception {
        String prefix =
                "Manifest: import(\"./Manifest.protos\")\n"
                        + "Plans: import(\"./RepositoryCorpusPlans.protos\")\n"
                        + "cases: Manifest.planCases(Plans.load(\""
                        + corpusId
                        + "\"))\n";
        assertEquals(count, completedInteger(prefix + "cases.size()"));
        assertEquals(firstPath, completedString(prefix + "Manifest.casePath(cases[0])"));
        assertEquals(
                lastPath,
                completedString(
                        prefix + "Manifest.casePath(cases[cases.size() - 1])"));
    }

    private static String expectation(String corpusId, int index) throws Exception {
        return completedString(
                "Manifest: import(\"./Manifest.protos\")\n"
                        + "Plans: import(\"./RepositoryCorpusPlans.protos\")\n"
                        + "cases: Manifest.planCases(Plans.load(\""
                        + corpusId
                        + "\"))\n"
                        + "Manifest.caseExpectation(cases["
                        + index
                        + "])");
    }

    private static String path(String corpusId, int index) throws Exception {
        return completedString(
                "Manifest: import(\"./Manifest.protos\")\n"
                        + "Plans: import(\"./RepositoryCorpusPlans.protos\")\n"
                        + "cases: Manifest.planCases(Plans.load(\""
                        + corpusId
                        + "\"))\n"
                        + "Manifest.casePath(cases["
                        + index
                        + "])");
    }

    private static int completedInteger(String source) throws Exception {
        ProtosExecutionOutcome outcome = execute(source);
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
        return Integer.parseInt(com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(outcome.value()));
    }

    private static String completedString(String source) throws Exception {
        ProtosExecutionOutcome outcome = execute(source);
        assertEquals(ProtosExecutionOutcome.State.COMPLETED, outcome.state());
        return assertInstanceOf(ProtosStringValue.class, outcome.value()).value();
    }

    /** PERF031 class-local Prelude preparation; every invocation keeps a fresh activation. */
    private static final class SharedPrelude {
        private static final ProtosPrelude INSTANCE = create();

        private static ProtosPrelude create() {
            try {
                ProtosBundledToolModuleResolver resolver =
                        new ProtosBundledToolModuleResolver(
                                "test",
                                TOOL_ROOT,
                                TOOL_ROOT.resolveSibling("shared"),
                                new ProtosStandardLibraryModuleResolver(STANDARD_LIBRARY));
                return new ProtosCoreBootstrap().bootstrap(CORE, resolver);
            } catch (Exception exception) {
                throw new ExceptionInInitializerError(exception);
            }
        }
    }

    private static ProtosExecutionOutcome execute(String source) throws Exception {
        ProtosPrelude prelude = SharedPrelude.INSTANCE;
        return ProtosTestExecutionSupport.execute(source, com.guillermomolina.protos.execution.ProtosTestExecutionSupport.toolHarnessActivation(prelude, "test"));
    }
}
