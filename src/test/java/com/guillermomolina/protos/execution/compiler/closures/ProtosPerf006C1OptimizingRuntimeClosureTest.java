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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.Truffle;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * PERF006-C1 optimizing-runtime closure and PLAT033 packaging-boundary evidence: no profile,
 * including the Native Image profiles, selects the fallback runtime.
 */
final class ProtosPerf006C1OptimizingRuntimeClosureTest {
    private static final String EXPECTED_RUNTIME =
            "com.oracle.truffle.runtime.hotspot.HotSpotTruffleRuntime";
    /** The Native Image profiles: the distributed executable and the I130-C2 JUnit test image. */
    private static final String NATIVE_PROFILE = "native";
    private static final String NATIVE_TLS_TESTS_PROFILE = "native-tls-tests";

    @Test
    void surefireUsesExactOptimizingRuntimeWithoutSuppression() {
        String runtime = Truffle.getRuntime().getClass().getName();
        System.out.println("PERF006_C1_SUREFIRE_RUNTIME=" + runtime);

        assertEquals(EXPECTED_RUNTIME, runtime);
        assertNotEquals("false", System.getProperty("polyglot.engine.WarnInterpreterOnly"));
        assertNotEquals("true", System.getProperty("truffle.UseFallbackRuntime"));

        System.out.println("PERF006_C1_SUREFIRE_OPTIMIZING_RUNTIME=PASS");
        System.out.println("PERF006_C1_WARNING_SUPPRESSION=NO");
    }

    @Test
    void checkoutPackagingKeepsOptimizerOutsideShadedJar() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        String launcher = Files.readString(Path.of("bin/protos"));

        assertTrue(pom.contains("<artifactId>truffle-runtime</artifactId>"));
        assertTrue(pom.contains("<scope>runtime</scope>"));
        assertTrue(pom.contains("<exclude>org.graalvm.*:*</exclude>"));
        assertTrue(pom.contains("<id>materialize-canonical-graal-runtime-plane</id>"));
        assertTrue(pom.contains("<graphRoots>"));
        assertTrue(pom.contains("<prependGroupId>true</prependGroupId>"));
        assertTrue(pom.contains("<stripVersion>false</stripVersion>"));
        assertTrue(pom.contains("${project.build.directory}/runtime"));

        assertTrue(launcher.contains("RUNTIME_DIR=$ROOT/target/runtime"));
        assertTrue(launcher.contains("*truffle-runtime-*.jar"));
        assertTrue(launcher.contains("*truffle-compiler-*.jar"));
        assertTrue(launcher.contains("-cp \"$JAR:$RUNTIME_DIR/*\""));
        assertFalse(launcher.contains("-jar \"$JAR\""));

        // The Native Image profiles no longer select the fallback runtime: no
        // profile, property or launcher pins it or silences its notice.
        String nativeProfile = profile(pom, NATIVE_PROFILE);
        assertFalse(pom.contains("UseFallbackRuntime"));
        assertFalse(pom.contains("protos.native.fallbackRuntime"));
        assertFalse(pom.contains("WarnInterpreterOnly"));
        // I170: Native Image reads the Native-only staged classes directory (application
        // classes plus the integrated FFM provider), never the shaded checkout JAR.
        assertTrue(
                nativeProfile.contains(
                        "<classesDirectory>${protos.native.classes}</classesDirectory>"));
        assertTrue(
                nativeProfile.contains(
                        "<protos.native.classes>${project.build.directory}/native-classes"
                                + "</protos.native.classes>"));
        assertFalse(nativeProfile.contains("<protos.shade.skip>true</protos.shade.skip>"));
        assertFalse(launcher.contains("WarnInterpreterOnly=false"));
        assertFalse(launcher.contains("UseFallbackRuntime=true"));

        System.out.println("PERF006_C1_SHADED_OPTIMIZER=NO");
        System.out.println("PERF006_C1_CHECKOUT_RUNTIME_PLANE=PASS");
        System.out.println("PLAT045_NATIVE_PROFILE_FALLBACK_RUNTIME=NO");
        System.out.println("PLAT045_JVM_FALLBACK_RUNTIME=NO");
        System.out.println("BUG014_NATIVE_PROFILE_SHADE_SKIP=NO");
        System.out.println("BUG014_NATIVE_PROFILE_APPLICATION_INPUT=CLASSES_DIRECTORY");
    }

    /**
     * I130-C3: the Native JUnit profile selects exactly the two TLS classes by itself, so a direct
     * {@code mvn -Pnative-tls-tests test} builds the same image as {@code make test-native}, and a
     * stale Surefire unique-ID selection never reaches that image.
     */
    @Test
    void nativeTlsTestsProfileSelectsExactlyTheTlsClasses() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        String nativeTlsTestsProfile = profile(pom, NATIVE_TLS_TESTS_PROFILE);

        int surefire =
                nativeTlsTestsProfile.indexOf("<artifactId>maven-surefire-plugin</artifactId>");
        assertTrue(surefire >= 0, "native-tls-tests must configure Surefire locally");
        int includesStart = nativeTlsTestsProfile.indexOf("<includes>", surefire);
        int includesEnd = nativeTlsTestsProfile.indexOf("</includes>", surefire);
        assertTrue(
                includesStart > surefire
                        && includesEnd > includesStart
                        && includesEnd < nativeTlsTestsProfile.indexOf("</plugin>", surefire),
                "the TLS selection must belong to the profile-local Surefire plugin");
        String includes = nativeTlsTestsProfile.substring(includesStart, includesEnd);
        assertEquals(2, occurrences(includes, "<include>"));
        assertEquals(
                1, occurrences(includes, "<include>**/ProtosTlsClientIntegrationTest.java</include>"));
        assertEquals(1, occurrences(includes, "<include>**/ProtosTlsTrustTest.java</include>"));
        // Only the directory part may be a wildcard; no class-name pattern selects other tests.
        assertFalse(includes.replace("<include>**/", "<include>").contains("*"));
        assertEquals(1, occurrences(nativeTlsTestsProfile, "<includes>"));
        assertFalse(nativeTlsTestsProfile.contains("<test>"));

        int cleanup =
                nativeTlsTestsProfile.indexOf(
                        "<delete dir=\"${project.build.directory}/maven-surefire-plugin-test-ids\""
                                + " quiet=\"true\"/>");
        int prepare = nativeTlsTestsProfile.indexOf("<id>prepare-native-tls-tests-init-args</id>");
        assertTrue(
                prepare >= 0 && cleanup > prepare,
                "the stale Surefire unique IDs must be removed by the profile's antrun execution");
        assertTrue(
                nativeTlsTestsProfile
                        .substring(prepare, cleanup)
                        .contains("<phase>process-test-classes</phase>"),
                "the cleanup must run before Surefire");

        // The shared test Polyglot context owner is initialized at image run time, only in the
        // JUnit image; the production init-args policy is not changed for it.
        String runTimeTestContext =
                "<buildArg>--initialize-at-run-time="
                        + "com.guillermomolina.protos.execution.ProtosTestExecutionSupport"
                        + "</buildArg>";
        assertEquals(1, occurrences(nativeTlsTestsProfile, runTimeTestContext));
        assertFalse(
                Files.readString(Path.of("scripts/native-generate-init-args.sh"))
                        .contains("ProtosTestExecutionSupport"));

        // The selection stays profile-local: the ordinary JVM suite is never restricted.
        String outside = pom.replace(nativeTlsTestsProfile, "");
        assertFalse(outside.contains("ProtosTlsClientIntegrationTest"));
        assertFalse(outside.contains("ProtosTlsTrustTest"));
        assertFalse(outside.contains("maven-surefire-plugin-test-ids"));

        System.out.println("I130_C3_NATIVE_TLS_TESTS_SELECTION=PROFILE_LOCAL_EXACT");
        System.out.println("I130_C3_NATIVE_TLS_TESTS_STALE_IDS=CLEANED");
    }

    /**
     * The test-only TLS JUnit image selects its optimization level through a profile-local
     * property (O2 by default, quick-build only on explicit override); the production executable
     * keeps its own optimization level and never sees that property.
     */
    @Test
    void nativeTlsTestOptimizationIsIsolatedFromTheProductionImage() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        String nativeTlsTestsProfile = profile(pom, NATIVE_TLS_TESTS_PROFILE);
        String nativeProfile = profile(pom, NATIVE_PROFILE);
        String property = "protos.native.tls.optimization";

        assertEquals(
                1,
                occurrences(
                        nativeTlsTestsProfile,
                        "<" + property + ">-O2</" + property + ">"));
        assertEquals(
                1,
                occurrences(nativeTlsTestsProfile, "<buildArg>${" + property + "}</buildArg>"));
        assertFalse(nativeTlsTestsProfile.contains("<buildArg>-Ob</buildArg>"));
        assertFalse(nativeTlsTestsProfile.contains("<buildArg>-O2</buildArg>"));

        String outside = pom.replace(nativeTlsTestsProfile, "");
        assertFalse(outside.contains(property), "the optimization property is TLS-profile local");
        assertFalse(nativeProfile.contains(property));
        assertFalse(nativeProfile.contains("<buildArg>-O"), "production keeps its optimization level");
        assertFalse(pom.contains("<buildArg>-Ob</buildArg>"), "no image is quick-built by default");

        String makefile = Files.readString(Path.of("Makefile"));
        assertTrue(makefile.contains("test-native-tls: NATIVE_TLS_OPTIMIZATION := -O2\n"));
        assertTrue(makefile.contains("test-native-tls-quick: NATIVE_TLS_OPTIMIZATION := -Ob\n"));
        assertEquals(1, occurrences(makefile, "-D" + property + "=$(NATIVE_TLS_OPTIMIZATION)"));

        System.out.println("GITHUB027_NATIVE_TLS_TEST_OPTIMIZATION=PROFILE_LOCAL_O2_DEFAULT");
    }

    /** Native admission requires guest Tier-2 JIT for both root families (supersedes PLAT045). */
    @Test
    void nativeAdmissionRequiresGuestTier2Jit() throws Exception {
        String script = Files.readString(Path.of("scripts/native-test.sh"));

        assertTrue(script.contains("-Dpolyglot.engine.TraceCompilation=true"));
        assertTrue(script.contains("-Dpolyglot.engine.CompileImmediately=true"));
        assertTrue(script.contains("-Dpolyglot.engine.BackgroundCompilation=false"));
        assertTrue(script.contains("-Dpolyglot.engine.CompilationFailureAction=Print"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=PASS"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_FALLBACK_RUNTIME_SELECTED"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_OPT_FAILED"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_FRAME_WITHOUT_BOXING"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_COMPILATION"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_NO_BYTECODE_ROOT_TIER2"));
        assertTrue(script.contains("NATIVE_GUEST_JIT=FAIL_NO_BUILTIN_CALL_ROOT_TIER2"));
        assertTrue(script.contains("NATIVE_TEST_TOOL_SMOKE=PASS"));
        assertTrue(script.contains("NATIVE_DAP_STACKTRACE_REGRESSION=PASS"));
        assertFalse(script.contains("NATIVE_INTERPRETER_ONLY"));
        assertFalse(script.contains("UNSUPPORTED_UPSTREAM_ORACLE_GRAAL_14579"));
        assertFalse(script.contains("WarnInterpreterOnly"));

        System.out.println("NATIVE_GUEST_JIT_ADMISSION=TIER2_REQUIRED");
    }

    private static String profile(String pom, String id) {
        int start = pom.indexOf("<id>" + id + "</id>");
        assertTrue(start >= 0, id + " profile missing");
        int end = pom.indexOf("</profile>", start);
        assertTrue(end > start, id + " profile unterminated");
        return pom.substring(start, end);
    }

    private static int occurrences(String text, String fragment) {
        int count = 0;
        for (int at = text.indexOf(fragment); at >= 0; at = text.indexOf(fragment, at + 1)) {
            count++;
        }
        return count;
    }
}
