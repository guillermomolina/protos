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

import com.guillermomolina.protos.runtime.ProtosBinary64Rounding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosStandardNumberOrderingProtocol.Comparison;
import com.guillermomolina.protos.runtime.ProtosFloatValue;
import com.guillermomolina.protos.runtime.ProtosLargeIntegerValue;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.oracle.truffle.api.bytecode.BytecodeTier;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

/** I091 compact numeric paths must agree exactly with the arbitrary-precision semantics. */
final class ProtosI091CompactNumericPathsTest {
    @Test
    void complexEqualityRemainsExactThroughCachedBytecodeAndCompilation() {
        // Like the existing graph tests, actual Graal compilation is an explicit audit.
        boolean compile = Boolean.getBoolean("protos.numeric.compilationRegression");
        ByteArrayOutputStream trace = new ByteArrayOutputStream();
        Engine.Builder builder = Engine.newBuilder(ProtosLanguage.ID);
        if (compile) {
            builder.allowExperimentalOptions(true)
                    .option("engine.CompileImmediately", "true")
                    .option("engine.BackgroundCompilation", "false")
                    .option("engine.CompilationFailureAction", "Throw")
                    .option("engine.TraceCompilation", "true")
                    .logHandler(trace);
        }
        try (Engine engine = builder.build();
                Context context = Context.newBuilder(ProtosLanguage.ID)
                        .engine(engine)
                        .option("protos.CoreRoot", Path.of("protos", "lib", "core").toAbsolutePath().toString())
                        .build()) {
            context.eval(ProtosLanguage.ID, """
                    equal: (left, right) => left == right
                    half: Complex(1 / 2, -0.0)
                    pair: Complex(1 / 2, 3 / 4)
                    floatingPair: Complex(0.5, 0.75)
                    large: Complex(1267650600228229401496703205377, 0.5)
                    rounded: Complex(1267650600228229401496703205376.0, 1 / 2)
                    run: () => {
                        equal(pair, floatingPair) && equal(floatingPair, pair) &&
                            equal(half, 0.5) && equal(0.5, half) &&
                            !equal(large, rounded) && !equal(rounded, large) &&
                            !equal(pair, 0.5) && !equal(0.5, pair) &&
                            equal(42, 42.0)
                    }
                    0
                    """);
            Value run = context.getBindings(ProtosLanguage.ID).getMember("run");
            ProtosBytecodeRootNode root;
            context.enter();
            try {
                ProtosClosureValue closure = assertInstanceOf(ProtosClosureValue.class,
                        ProtosLanguageContext.current().embeddedProcessOrNull()
                                .selectedModuleContext().orElseThrow().readLocalSlot("run").orElseThrow());
                root = closure.executionPlan().orElseThrow().bytecodeActivationRootForTesting();
            } finally {
                context.leave();
            }
            for (int invocation = 0; invocation < 32; invocation++) {
                assertTrue(run.execute().asBoolean());
            }
            assertEquals(BytecodeTier.CACHED, root.getBytecodeNode().getTier());
            if (compile) {
                String output = trace.toString(StandardCharsets.UTF_8);
                assertTrue(output.lines().anyMatch(line ->
                                line.contains("opt done") && line.contains(root.toString())),
                        "The equality workload root must actually compile: " + output);
                assertTrue(run.execute().asBoolean());
            }
        }
    }

    @Test
    void exactQuotientRoundingAgreesAcrossCompactAndScaledPaths() throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"));
        assertEquals(1.0 / 3.0, divide(1L, 3L));
        assertEquals(-2.5, divide(-5L, 2L));
        assertEquals(
                Double.doubleToRawLongBits(0.0d), Double.doubleToRawLongBits(divide(0L, -5L)));
        assertThrows(ArithmeticException.class, () -> divide(1L, 0L));

        // 2^53 + 1 lies halfway between two binary64 values and rounds to even.
        assertEquals(0x1p53, divide((1L << 53) + 1L, 1L));
        assertEquals(0x1p53 + 4.0, divide((1L << 53) + 3L, 1L));
        assertEquals(
                (double) Long.MAX_VALUE / 3.0,
                divide(Long.MAX_VALUE, 3L),
                Math.ulp((double) Long.MAX_VALUE / 3.0));
        assertEquals(
                0x1p64 / 3.0,
                ProtosBinary64Rounding.divideExactIntegers(
                        com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64), prelude),
                        Long.valueOf(3L)));
        assertEquals(
                0x1p63,
                ProtosBinary64Rounding.roundExactInteger(Long.valueOf(Long.MAX_VALUE)));
    }

    @Test
    void mixedOrderingIsExactForCompactIntegers() throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"));
        assertEquals(Comparison.GREATER, compare(Long.valueOf(3L), 2.5));
        assertEquals(Comparison.LESS, compare(Long.valueOf(-2L), 2.5));
        assertEquals(Comparison.GREATER, compare(Long.valueOf(-2L), -2.5));
        assertEquals(Comparison.EQUAL, compare(Long.valueOf(0L), -0.0));
        assertEquals(Comparison.EQUAL, compare(Long.valueOf(Long.MIN_VALUE), -0x1p63));
        assertEquals(Comparison.LESS, compare(Long.valueOf(Long.MAX_VALUE), 0x1p63));
        assertEquals(
                Comparison.LESS,
                compare(Long.valueOf(Long.MIN_VALUE + 1L), -0x1p63 + 2048.0));
        assertEquals(
                Comparison.GREATER,
                compare(Long.valueOf(Long.MIN_VALUE), Double.NEGATIVE_INFINITY));
        assertEquals(Comparison.UNORDERED, compare(Long.valueOf(1L), Double.NaN));
        assertEquals(
                Comparison.LESS,
                compare(com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(BigInteger.ONE.shiftLeft(64), prelude), 0x1p65));
    }

    @Test
    void largeIntegerOrderingAgainstFloatsIsExactWithoutFloatMaterialization() throws IOException {
        ProtosPrelude prelude = new ProtosCoreBootstrap()
                .bootstrap(Path.of("protos", "lib", "core"));
        BigInteger twoPow64 = BigInteger.ONE.shiftLeft(64);
        BigInteger[] integers = {
            twoPow64, twoPow64.add(BigInteger.ONE), twoPow64.subtract(BigInteger.ONE),
            twoPow64.add(BigInteger.ONE.shiftLeft(11)), twoPow64.add(BigInteger.ONE.shiftLeft(12)),
            BigInteger.ONE.shiftLeft(63), BigInteger.ONE.shiftLeft(70),
            BigInteger.ONE.shiftLeft(1100), BigInteger.ONE.shiftLeft(63).negate().subtract(
                    BigInteger.ONE)
        };
        double[] floats = {
            0x1p63, 0x1p64, -0x1p64, 0x1p64 + 0x1p12, 0x1.fffffffffffffp63, 0x1p70, -0x1p70,
            0x1p1023, -0x1p63, Double.MAX_VALUE, 1.5, -1.5
        };
        for (BigInteger exact : integers) {
            Object integer = com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerFromHost(exact, prelude);
            for (double floating : floats) {
                // Every Integer here is at least 2^63 in magnitude, so truncating a fractional
                // Float cannot turn an inequality into equality.
                int expected = exact.compareTo(new BigDecimal(floating).toBigInteger());
                Comparison actual = compare(integer, floating);
                assertEquals(
                        expected < 0 ? Comparison.LESS
                                : expected > 0 ? Comparison.GREATER : Comparison.EQUAL,
                        actual,
                        exact + " <=> " + floating);
                assertEquals(
                        expected == 0,
                        ProtosCurrentNumericRelations.numericEquals(
                                integer, new ProtosFloatValue(floating)));
            }
        }
    }

    @Test
    void integralBinary64ExtractionSplitsAtTheSignedLongRange() throws IOException {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        Long minimum = assertInstanceOf(
                Long.class,
                ProtosBinary64Rounding.integralBinary64(-0x1p63, prelude));
        assertEquals(Long.MIN_VALUE, minimum.longValue());

        ProtosLargeIntegerValue twoPow63 = assertInstanceOf(
                ProtosLargeIntegerValue.class,
                ProtosBinary64Rounding.integralBinary64(0x1p63, prelude));
        assertSame(prelude.bigIntegerPrototype(), twoPow63.parent().orElseThrow());
        assertEquals((BigInteger.ONE.shiftLeft(63)).toString(), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(twoPow63));
        assertEquals((BigInteger.ONE.shiftLeft(70).negate()).toString(), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(
                        ProtosBinary64Rounding.integralBinary64(
                                -0x1p70, prelude)));
        assertNull(ProtosBinary64Rounding.integralBinary64(
                0x1p-1074, prelude));
        assertNull(ProtosBinary64Rounding.integralBinary64(0.5, prelude));
    }

    @Test
    void mixedEqualityAndNormalHashAgreeForCompactIntegers() {
        Long integer = Long.valueOf(1L << 60);
        ProtosFloatValue floating = new ProtosFloatValue(0x1p60);
        assertTrue(ProtosCurrentNumericRelations.numericEquals(integer, floating));
        assertFalse(
                ProtosCurrentNumericRelations.numericEquals(
                        Long.valueOf((1L << 60) + 1L), floating));
        assertTrue(
                ProtosNumericValueSupport.sameInteger(
                        ProtosCurrentNumericRelations.normalHash(integer, null),
                        ProtosCurrentNumericRelations.normalHash(floating, null)));
        assertEquals(Long.toString(Double.hashCode(0.5)), com.guillermomolina.protos.runtime.ProtosNumericValueSupport.integerDecimalText(
                        ProtosCurrentNumericRelations.normalHash(new ProtosFloatValue(0.5), null)));
    }

    private static double divide(long numerator, long denominator) {
        return ProtosBinary64Rounding.divideExactIntegers(
                Long.valueOf(numerator), Long.valueOf(denominator));
    }

    private static Comparison compare(Object integer, double floating) {
        return ProtosCurrentNumericRelations.compare(integer, new ProtosFloatValue(floating));
    }
}
