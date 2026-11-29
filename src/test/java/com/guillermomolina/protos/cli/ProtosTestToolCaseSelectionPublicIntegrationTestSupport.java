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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;

/** Shared TOOL009-G2 / D185 public `protos test --list-cases` and `--case CASE_REF` support. */
abstract class ProtosTestToolCaseSelectionPublicIntegrationTestSupport {
    static final String CORPUS = "protos/corpus/library/uri";
    static final String PARSE_SOURCE = "uri/parse.protos";

    static final String PARSE_FILE =
            Path.of("protos", "tests", "library", "uri", "parse.protos").toString();

    static final String[] PARSE_SELECTORS = {
        "parse components", "parse invalid", "parse valid", "arity domain rejection"
    };

    static final String EXPECTED_BOOTSTRAP_STDOUT =
            "Protos test tool bootstrap\n" + "test\n";

    static void assertFailsBeforeScheduling(R result) {
        assertEquals(1, result.code());
        assertEquals("", result.out());
        assertFalse(result.err().contains("[library/uri]"), result::err);
    }

    static String parseRef(int index) {
        return ref(CORPUS, PARSE_SOURCE, PARSE_SELECTORS[index]);
    }

    static String document(String... selectors) {
        StringBuilder cases = new StringBuilder();
        for (String selector : selectors) {
            if (cases.length() > 0) {
                cases.append(',');
            }
            cases.append("{\"ref\":\"")
                    .append(ref(CORPUS, PARSE_SOURCE, selector))
                    .append("\",\"display\":\"")
                    .append(CORPUS)
                    .append(':')
                    .append(PARSE_SOURCE)
                    .append("::")
                    .append(selector)
                    .append("\"}");
        }
        return "{\"schema\":\"protos.test.cases/v1\",\"cases\":[" + cases + "]}\n";
    }

    /** Test-side D185 V1 reference for plain associations whose strings need no JSON escaping. */
    static String ref(String corpus, String path, String selector) {
        String payload = "[[\"" + corpus + "\",\"" + path + "\"],\"" + selector + "\"]";
        return "v1." + HexFormat.of().formatHex(payload.getBytes(StandardCharsets.UTF_8));
    }

    static R run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        int code =
                new ProtosCli()
                        .run(
                                args,
                                InputStream.nullInputStream(),
                                new PrintStream(out),
                                new PrintStream(err));

        return new R(
                code,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    /**
     * Runs the public CLI under a semantically equivalent repository scope. The Test Tool treats an
     * absent scope and explicit {@code all} as the same unfiltered selection, so either current
     * value reuses the in-process CLI (with the same repository home authority the existing
     * equal-scope reuse relies on); every non-equivalent scope still forks a real JVM.
     */
    static R runInScope(String scope, String... args) throws Exception {
        if (canRunInProcessForScope(scope)) {
            return run(args);
        }
        return runInExactEnvironment(scope, args);
    }

    /**
     * The in-process CLI is equivalent to the exact-environment child only when both the repository
     * scope and the repository home (the child's explicit PROTOS_HOME, the working directory) agree.
     */
    static boolean canRunInProcessForScope(String scope) {
        return equivalentRepositoryScope(scope, System.getenv("PROTOS_REPOSITORY_TEST_SCOPE"))
                && equivalentRepositoryHome(System.getenv("PROTOS_HOME"), Path.of(""));
    }

    /**
     * An absent or blank PROTOS_HOME resolves to the working directory; otherwise the configured path
     * must name exactly the repository root. No canonicalization or symlink resolution is applied.
     */
    static boolean equivalentRepositoryHome(String configuredHome, Path repositoryRoot) {
        if (configuredHome == null || configuredHome.isBlank()) {
            return true;
        }
        try {
            return Path.of(configuredHome).toAbsolutePath().equals(repositoryRoot.toAbsolutePath());
        } catch (java.nio.file.InvalidPathException exception) {
            return false;
        }
    }

    static boolean equivalentRepositoryScope(String requested, String current) {
        return java.util.Objects.equals(requested, current)
                || (unfilteredRepositoryScope(requested) && unfilteredRepositoryScope(current));
    }

    private static boolean unfilteredRepositoryScope(String scope) {
        return scope == null || "all".equals(scope);
    }

    static final String BUG044_JAVA_TOOL_OPTIONS = "-Xbatch";

    /**
     * BUG044: with the exact temporary {@code JAVA_TOOL_OPTIONS=-Xbatch} workaround, HotSpot may
     * prepend one host diagnostic line to child stderr. Only that exact leading line is separated
     * from the Tool's own stderr; everything else, including later identical text, is kept.
     */
    static String separateJvmToolOptionsDiagnostic(String stderr, String javaToolOptions) {
        if (!BUG044_JAVA_TOOL_OPTIONS.equals(javaToolOptions)) {
            return stderr;
        }
        String diagnostic =
                "Picked up JAVA_TOOL_OPTIONS: " + BUG044_JAVA_TOOL_OPTIONS + System.lineSeparator();
        return stderr.startsWith(diagnostic) ? stderr.substring(diagnostic.length()) : stderr;
    }

    /** Forks the real launcher with exactly this repository scope variable (absent when null). */
    static R runInExactEnvironment(String scope, String... args) throws Exception {
        java.util.List<String> command = new java.util.ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        // Match the launcher and Surefire's existing Truffle runtime admission.
        command.add("--enable-native-access=ALL-UNNAMED");
        command.add("--sun-misc-unsafe-memory-access=allow");
        command.add("-Dpolyglot.engine.WarnInterpreterOnly=false");
        command.add("-cp");
        command.add(System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")));
        command.add(ProtosCli.class.getName());
        command.addAll(java.util.List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("PROTOS_HOME", Path.of("").toAbsolutePath().toString());
        builder.environment().remove("PROTOS_REPOSITORY_TEST_SCOPE");
        if (scope != null) {
            builder.environment().put("PROTOS_REPOSITORY_TEST_SCOPE", scope);
        }
        Path stdout = java.nio.file.Files.createTempFile("protos-scope-", ".out");
        Path stderr = java.nio.file.Files.createTempFile("protos-scope-", ".err");
        Process child = null;
        try {
            child = builder.redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
            org.junit.jupiter.api.Assertions.assertTrue(
                    child.waitFor(180, java.util.concurrent.TimeUnit.SECONDS), "public CLI timed out");
            return new R(child.exitValue(), java.nio.file.Files.readString(stdout),
                    separateJvmToolOptionsDiagnostic(java.nio.file.Files.readString(stderr),
                            builder.environment().get("JAVA_TOOL_OPTIONS")));
        } finally {
            if (child != null && child.isAlive()) {
                child.destroyForcibly().waitFor();
            }
            java.nio.file.Files.deleteIfExists(stdout);
            java.nio.file.Files.deleteIfExists(stderr);
        }
    }

    record R(int code, String out, String err) {}
}
