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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** PERF025 structural evidence for proof-preserving Core String construction paths. */
final class ProtosPerf025StringProofPreservationTest {
    private static final Path STRING_PROTOCOL =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/execution/protocols/values/"
                            + "ProtosStandardStringProtocol.java");
    private static final Path ACTOR_TRANSFER =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/runtime/"
                            + "ProtosActorValueTransfer.java");
    private static final Path PARALLEL_RUNTIME =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/execution/runtime/concurrency/"
                            + "ProtosParallelRuntime.java");
    private static final Path DETACHED_EXECUTION =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/execution/foreign/api/"
                            + "ProtosDetachedExecutionValue.java");
    private static final Path DISCOVERY =
            Path.of(
                    "src/main/java/com/guillermomolina/protos/execution/tools/test/cases/"
                            + "ProtosTestLogicalCaseDiscoveryFacility.java");

    @Test
    void selectedStringBuiltinKernelsUsePositionalArgumentStorage() throws Exception {
        Path main = Path.of("src/main/java/com/guillermomolina/protos");
        String root = Files.readString(main.resolve("execution/bytecode/activation/ProtosBuiltinCallRootNode.java"));
        int body = root.indexOf("private Object executeBody(");
        int firstString = root.indexOf("if (kind == Kind.STRING_SIZE)", body);
        int collectionView = root.indexOf("List<?> supplied = activation.suppliedArgumentsForRuntime()", body);
        assertTrue(firstString > body && collectionView > firstString);
        String kernels = root.substring(firstString, collectionView);
        int previous = -1;
        for (String primitive : java.util.List.of(
                "if (kind == Kind.STRING_SIZE)",
                "if (kind == Kind.STRING_AT)",
                "if (kind == Kind.STRING_CONCATENATION)",
                "if (kind == Kind.STRING_AGGREGATE)",
                "if (kind == Kind.STRING_HASH)")) {
            int position = kernels.indexOf(primitive);
            assertTrue(position > previous, primitive);
            previous = position;
        }
        assertTrue(kernels.contains("activation.suppliedArgumentCountForRuntime()"));
        assertTrue(kernels.contains("activation.suppliedArgumentForRuntime(0)"));
        assertTrue(kernels.contains("activation.suppliedArgumentArrayForRuntime()"));
        for (String collectionCall : java.util.List.of(".size()", ".isEmpty()", ".get(", ".iterator()", ".toArray()")) {
            assertFalse(kernels.contains(collectionCall), collectionCall);
        }
        String protocol = Files.readString(STRING_PROTOCOL);
        assertTrue(protocol.contains("int suppliedCount"));
        assertTrue(protocol.contains("Object[] supplied"));
        String value = Files.readString(main.resolve("runtime/values/ProtosStringValue.java"));
        int positional = value.indexOf("ProtosStringValue receiver, Object[] supplied,");
        assertTrue(positional >= 0);
        String aggregate = value.substring(positional, value.indexOf("\n    }", positional));
        assertFalse(aggregate.contains("List"));
        assertFalse(aggregate.contains(".iterator()"));
        assertFalse(aggregate.contains(".toArray()"));
    }

    @Test
    void standardStringProductivePathsDoNotForgetEstablishedUnicodeProof() throws Exception {
        String protocol = Files.readString(STRING_PROTOCOL);

        assertFalse(protocol.contains("codePointCount("));
        assertFalse(protocol.contains("new ProtosStringValue(scalar)"));
        assertFalse(
                protocol.contains(
                        "new ProtosStringValue(receiver.value() + right.value())"));
        assertFalse(protocol.contains("new ProtosStringValue(result.toString())"));

        assertTrue(protocol.contains("receiver.scalarCountForRuntime(length)"));
        assertTrue(protocol.contains("receiver.scalarAtForRuntime((int) index, substring)"));
        assertTrue(protocol.contains("ProtosStringValue.concatenateForRuntime(receiver, right, concat)"));
        assertTrue(protocol.contains("ProtosStringValue.concatenateAllForRuntime("));
    }

    @Test
    void canonicalStringKernelsAndTraversalDoNotReturnToHostText() throws Exception {
        Path main = Path.of("src/main/java/com/guillermomolina/protos");
        String value = Files.readString(main.resolve("runtime/values/ProtosStringValue.java"));
        assertTrue(value.contains("private final TruffleString text;"));
        assertFalse(value.contains("private final String"));
        assertFalse(value.contains("private final int scalarCount"));
        assertFalse(value.contains("codePointAt("));
        assertFalse(value.contains("Character.charCount("));
        assertFalse(value.contains("StringBuilder result"));
        assertTrue(value.contains("TruffleStringBuilder.createUTF32()"));
        assertTrue(value.contains("return new ProtosStringValue(text);"));
        assertTrue(value.contains("substringNode.execute(text, wanted, 1, UTF_32, false)"));

        String identity = Files.readString(main.resolve("runtime/ProtosIdentity.java"));
        String hash = Files.readString(main.resolve("execution/protocols/values/ProtosStandardHashSupport.java"));
        String equality = Files.readString(main.resolve("execution/bytecode/numeric/ProtosRichCompareEqNode.java"));
        for (String source : java.util.List.of(identity, hash, equality)) {
            assertFalse(source.contains(".value()"));
        }
        String addition = Files.readString(main.resolve("execution/bytecode/numeric/ProtosNumberAddNode.java"));
        assertFalse(addition.contains("TruffleBoundary"));
        assertTrue(addition.contains("@Shared(\"concat\") @Cached TruffleString.ConcatNode"));

        String traversal = Files.readString(main.resolve(
                "execution/bytecode/activation/structured/ProtosStructuredEachCalls.java"));
        String state = traversal.substring(traversal.indexOf("static final class PreparedValueEachCall"),
                traversal.indexOf("static final class", traversal.indexOf("static final class PreparedValueEachCall") + 1));
        assertFalse(state.contains("private final String"));
        assertFalse(state.contains("scalarEnd"));
        assertFalse(state.contains("codePointAt("));
        assertFalse(state.contains("new ProtosStringValue("));
        assertFalse(state.contains("@Cached"));
        assertFalse(state.contains("@Child"));
        assertFalse(java.util.regex.Pattern.compile(
                "(?m)^\\s*private[^;\\n]*TruffleString\\.[^;\\n]*Node\\s+\\w+\\s*[;=]").matcher(state).find());
        assertTrue(state.contains("text.scalarAtForRuntime(index, substring)"));

        String root = Files.readString(main.resolve("execution/bytecode/activation/ProtosBytecodeRootNode.java"));
        for (String operation : java.util.List.of("BinarySubscript", "GetLen", "StructuredTryStandardKeyOperation",
                "Identity", "PrepareStructuredLocalEach", "StructuredPrepareChildCall")) {
            int start = root.indexOf("public static final class " + operation + " {");
            int end = root.indexOf("public static final class", start + 1);
            assertFalse(root.substring(start, end).contains("getUncached()"), operation);
        }
        int fused = root.indexOf("abstract static class CellLocalSubscriptNode");
        assertFalse(root.substring(fused, root.indexOf("public static final class SetItem", fused)).contains("getUncached()"));
    }

    @Test
    void encodingBodiesUseOwnedCodecNodesOutsideTheGenericNativeBoundary() throws Exception {
        Path main = Path.of("src/main/java/com/guillermomolina/protos");
        String root = Files.readString(main.resolve("execution/bytecode/activation/ProtosBuiltinCallRootNode.java"));
        for (String child : java.util.List.of(
                "@Child private TruffleString.FromByteArrayNode",
                "@Child private TruffleString.IsValidNode",
                "@Child private TruffleString.SwitchEncodingNode",
                "@Child private TruffleString.CopyToByteArrayNode",
                "@Child private TruffleString.GetCodeRangeNode")) {
            assertTrue(root.contains(child), child);
        }
        int constructor = root.indexOf("ProtosBuiltinCallRootNode(ProtosLanguage language");
        String construction = root.substring(constructor, root.indexOf("public Object execute(", constructor));
        assertTrue(constructor >= 0, "Missing kind-specialized constructor");
        assertTrue(construction.contains("ProtosBuiltinCallRootNode(ProtosLanguage language, Kind kind)"));
        int kindSwitch = construction.indexOf("switch (kind)");
        int encodeNodes = construction.indexOf("case ENCODING_ENCODE -> {");
        int decodeNodes = construction.indexOf("case ENCODING_DECODE -> {");
        int generalNodes = construction.indexOf("case GENERAL -> {");
        assertTrue(kindSwitch >= 0 && encodeNodes > kindSwitch && decodeNodes > encodeNodes
                && generalNodes > decodeNodes);
        String encodeCreation = construction.substring(encodeNodes, decodeNodes);
        assertTrue(encodeCreation.contains("TruffleString.SwitchEncodingNode.create()"));
        assertTrue(encodeCreation.contains("TruffleString.CopyToByteArrayNode.create()"));
        assertTrue(encodeCreation.contains("TruffleString.GetCodeRangeNode.create()"));
        assertFalse(encodeCreation.contains("FromByteArrayNode.create()"));
        assertFalse(encodeCreation.contains("IsValidNode.create()"));
        String decodeCreation = construction.substring(decodeNodes, generalNodes);
        assertTrue(decodeCreation.contains("TruffleString.FromByteArrayNode.create()"));
        assertTrue(decodeCreation.contains("TruffleString.IsValidNode.create()"));
        assertTrue(decodeCreation.contains("TruffleString.SwitchEncodingNode.create()"));
        assertFalse(decodeCreation.contains("CopyToByteArrayNode.create()"));
        assertFalse(decodeCreation.contains("GetCodeRangeNode.create()"));

        int body = root.indexOf("private Object executeBody(");
        int actualBody = root.indexOf(
                "ProtosNativeClosureBody body = closure.nativeBodyOrNullForRuntime();", body);
        int structured = root.indexOf("StructuredNativeInvocation.forBodyOrNull(", body);
        int stringHash = root.indexOf("if (kind == Kind.STRING_HASH)", body);
        int encode = root.indexOf("if (kind == Kind.ENCODING_ENCODE)", body);
        int decode = root.indexOf("if (kind == Kind.ENCODING_DECODE)", body);
        int collectionView = root.indexOf("List<?> supplied = activation.suppliedArgumentsForRuntime()", body);
        assertTrue(actualBody > body && structured > actualBody && stringHash > structured
                && encode > stringHash && decode > encode && collectionView > decode);
        String typed = root.substring(encode, collectionView);
        assertTrue(typed.contains("ProtosStandardEncodingProtocol.encode(body, activation, count,"));
        assertTrue(typed.contains("encodingSwitch, encodedToBytes, textCodeRange)"));
        assertTrue(typed.contains("ProtosStandardEncodingProtocol.decode(activation, count,"));
        assertTrue(typed.contains("encodedFromBytes, encodedIsValid, encodingSwitch)"));
        assertFalse(typed.contains("executeNative("));
        assertFalse(typed.contains("getUncached()"));
        for (String collectionCall : java.util.List.of(".size()", ".get(", ".toArray()")) {
            assertFalse(typed.contains(collectionCall), collectionCall);
        }

        String protocol = Files.readString(main.resolve("execution/protocols/io/ProtosStandardEncodingProtocol.java"));
        assertFalse(protocol.contains(".value()"));
        assertFalse(protocol.contains("new ProtosStringValue("));
        assertFalse(protocol.contains("new ProtosBytesValue("));
        assertTrue(protocol.contains("encoding.encodeForRuntime(text, ((EncodeBody) body).bytesPrototype,"));
        assertTrue(protocol.contains("encoding.decodeForRuntime(bytes, fromBytes, isValid, switchEncoding)"));

        String encoding = Files.readString(main.resolve("runtime/io/ProtosEncodingValue.java"));
        String strict = encoding.substring(
                encoding.indexOf("private ProtosStringValue decodePortableOwned("),
                encoding.indexOf("private static ProtosStringValue hostString("));
        assertTrue(strict.contains("ProtosStringValue.fromOwnedEncodedOctetsForRuntime("));
        for (String reconstruction : java.util.List.of("new String(", "StringBuilder", "DecodedUnit",
                "ScalarStep", "preview(", "Character.")) {
            assertFalse(strict.contains(reconstruction), reconstruction);
        }
        int replacement = strict.indexOf("if (decodingErrorPolicy == DecodingErrorPolicy.REPLACE)");
        assertTrue(replacement > strict.indexOf("ProtosStringValue.fromOwnedEncodedOctetsForRuntime("));
        String portableEncode = encoding.substring(
                encoding.indexOf("private byte[] encodePortableOctets("),
                encoding.indexOf("private byte[] encodeThroughHostCodec("));
        for (String hostConversion : java.util.List.of(".value()", "CharsetEncoder", "newStreamingEncoderForRuntime",
                "concatenateEncodedBytes", "charset(")) {
            assertFalse(portableEncode.contains(hostConversion), hostConversion);
        }
        int representable = portableEncode.indexOf("isSupersetOf(TruffleString.CodeRange.BMP)");
        assertTrue(representable >= 0 && representable < portableEncode.indexOf("switchEncoding.execute("));

        String value = Files.readString(main.resolve("runtime/values/ProtosStringValue.java"));
        String construct = value.substring(value.indexOf("static ProtosStringValue fromOwnedEncodedOctetsForRuntime("),
                value.indexOf("public TruffleString textForRuntime()"));
        assertTrue(construct.indexOf("isValid.execute(encoded, encoding)")
                < construct.indexOf("switchEncoding.execute(encoded, UTF_32)"));
        assertFalse(construct.contains("toJavaString"));
    }

    @Test
    void crossDomainAndDiscoveryCopiesPreserveStringProofMetadata() throws Exception {
        String actor = Files.readString(ACTOR_TRANSFER);
        String parallel = Files.readString(PARALLEL_RUNTIME);
        String detached = Files.readString(DETACHED_EXECUTION);
        String discovery = Files.readString(DISCOVERY);

        assertFalse(actor.contains("new ProtosStringValue(string.value())"));
        assertFalse(parallel.contains("new ProtosStringValue(x.value())"));
        assertFalse(detached.contains("new ProtosStringValue(string.value())"));
        assertFalse(discovery.contains("new ProtosStringValue(corpusId.value())"));
        assertFalse(discovery.contains("new ProtosStringValue(sourcePath.value())"));
        assertFalse(discovery.contains("new ProtosStringValue(value.value())"));

        assertTrue(actor.contains("string.copyForRuntime()"));
        assertTrue(parallel.contains("x.copyForRuntime()"));
        assertTrue(detached.contains("string.copyForRuntime()"));
        assertTrue(discovery.contains("corpusId.copyForRuntime()"));
        assertTrue(discovery.contains("sourcePath.copyForRuntime()"));
        assertTrue(discovery.contains("value.copyForRuntime()"));
    }
}
