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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Durable PERF006-B closure gate.
 *
 * <p>This class intentionally tests architecture/evidence rather than behavior duplication. The
 * semantic behavior suite remains the authority for calls, suspension, callbacks, handlers,
 * loops, cancellation and I/O. This gate prevents the retired replay backend from silently
 * becoming reachable again while PERF006-C/D and final PERF006 validation proceed.
 */
final class ProtosPerf006B6BFinalConformanceArchitectureTest {
    private static final Path MAIN =
            Path.of("src/main/java/com/guillermomolina/protos");
    private static final Path TEST =
            Path.of("src/test/java/com/guillermomolina/protos");

    @Test
    void productionTreeContainsNoLegacyReplayBackend() throws Exception {
        assertFalse(Files.exists(MAIN.resolve("execution/ProtosEvaluatorBridge.java")));
        assertFalse(Files.exists(MAIN.resolve("execution/ProtosEvaluatorSuspension.java")));
        assertFalse(Files.exists(MAIN.resolve("runtime/ProtosEvaluatorContinuation.java")));

        String mainSources = allJavaUnder(MAIN);
        assertFalse(mainSources.contains("ProtosEvaluatorBridge"));
        assertFalse(mainSources.contains("ProtosEvaluatorSuspension"));
        assertFalse(mainSources.contains("ProtosEvaluatorContinuation"));
        assertFalse(mainSources.contains(".executeProtos("));
        assertFalse(mainSources.contains(".executeAction("));
        assertFalse(mainSources.contains("evaluatorContinuation("));
    }

    @Test
    void publicParseAndCooperativeRootTaskAreBytecodeOnly() throws Exception {
        String language = readMain("execution/host/embedding/ProtosLanguage.java");
        String rootTask = readMain("execution/bytecode/activation/ProtosRootTaskExecution.java");

        // PLAT054-3: public parse still compiles only Bytecode; the host Context.eval entry wraps
        // that exact target, and runtime parsing unwraps it back to the Bytecode root.
        String languageContext = readMain("execution/host/embedding/ProtosLanguageContext.java");
        assertTrue(language.contains(
                "Source source = request.getSource();"));
        assertTrue(language.contains(
                "ProtosLanguageContext context = ProtosLanguageContext.current();"));
        assertTrue(language.replaceAll("\\s+", " ").contains(
                "new ProtosHostEvalRootNode(this, sourceCompiler.compileFor(context, source))"));
        String compiler = readMain("execution/host/embedding/ProtosSourceCompiler.java");
        assertTrue(compiler.contains(
                "return compileBytecode(source, context.languageForRuntime());"));
        assertTrue(compiler.contains(
                "return compileSurface(source, language, surface);"));
        assertTrue(compiler.contains("new CanonicalToBytecodeLowerer("));
        assertTrue(languageContext.contains("return hostEntry.bytecodeTarget();"));
        assertTrue(
                rootTask.contains(
                        "cooperative RootTask execution requires a semantic Bytecode root"));
        assertTrue(rootTask.contains("ProtosBytecodeTaskExecution.execute("));
        assertFalse(rootTask.contains("executeProtos("));
    }

    @Test
    void taskClosureAndSelectedCallEntryPointsAreCPrimeOnly() throws Exception {
        String closureInvoker = readMain("execution/bytecode/activation/ProtosClosureInvoker.java");
        String invocation = readMain("execution/bytecode/activation/ProtosInvocation.java");

        assertTrue(closureInvoker.contains("ProtosCallRequest.taskEntry("));
        assertTrue(closureInvoker.contains("ProtosBytecodeTaskExecution.executeRequest("));
        assertTrue(closureInvoker.contains("ProtosFunctionCallDispatchers.callFunctionUncached("));
        assertTrue(closureInvoker.contains("requireOutsideTask(caller, \"synchronous Closure invocation\")"));
        assertTrue(closureInvoker.contains("cannot execute inside a Task; use C-prime"));

        assertTrue(invocation.contains("ProtosCallRequest.taskEntry("));
        assertTrue(invocation.contains("ProtosBytecodeTaskExecution.executeRequest("));
        assertTrue(invocation.contains("new ProtosBoundMethod(closure, receiver, selected.home())"));
        assertTrue(invocation.contains("return ProtosClosureInvoker.invokeImmediateMethod("));
        assertTrue(closureInvoker.contains("requireOutsideTask(caller, \"synchronous method invocation\")"));

    }

    @Test
    void plat032KeepsLogicalWrapperIdentityWhileCPrimeOwnsSuspendibleControl()
            throws Exception {
        String objectProtocol = readMain("execution/protocols/values/ProtosStandardObjectProtocol.java");
        String bytecodeRoot = readMain("execution/bytecode/activation/ProtosPreparedCalls.java");

        assertTrue(objectProtocol.contains("isStandardCallImplementation("));
        assertTrue(objectProtocol.contains("isCanonicalStandardCallSelection("));
        assertTrue(bytecodeRoot.contains("prepareStructuredObjectCall"));
        assertTrue(
                bytecodeRoot.contains(
                        "prepared Closure call has no PLAT032 Object.call capability"));
        assertTrue(bytecodeRoot.contains("ProtosCallRequest.selectedBody("));
        String builtin = readMain("execution/bytecode/activation/ProtosBuiltinCallRootNode.java");
        assertTrue(builtin.contains("StructuredNativeInvocation.forBodyOrNull("));
        assertTrue(builtin.contains("structuredDispatchTargetForEnteredContext(structured.declaration())"));
        String structured = readMain("execution/bytecode/lowering/ProtosStructuredDispatchLowerer.java");
        assertTrue(structured.contains("structuredBooleanChild"));
        assertTrue(structured.contains("emitCallRequest"));
    }

    @Test
    void cliPrintBackpressureRemainsOnCPrimeContinuationPath() throws Exception {
        String cliPrint = readMain("cli/ProtosCliPrintFacility.java");
        String futureProtocol = readMain("execution/protocols/actors/ProtosStandardFutureProtocol.java");

        assertTrue(cliPrint.contains("ProtosClosureValue.suspensionCapableNativeClosure("));
        assertTrue(cliPrint.contains("awaitFutureThenForContinuationForRuntime("));
        assertTrue(cliPrint.contains("invokePrivateWriteLineForCPrime("));
        assertTrue(cliPrint.contains("cPrimeBody.executeForBytecodeContinuation("));
        assertTrue(cliPrint.contains("caller.task().ifPresent(invocation::attachTask)"));
        assertFalse(cliPrint.contains("awaitTaskFutureThenForContinuationForRuntime("));
        assertTrue(
                cliPrint.contains(
                        "instanceof ProtosSuspensionCapableNativeClosureBody cPrimeBody"));
        assertTrue(
                futureProtocol.contains(
                        "public static Object awaitFutureThenForContinuationForRuntime("));
        String observation = futureProtocol.substring(
                futureProtocol.indexOf("private static Object observeValueForContinuation("),
                futureProtocol.indexOf("/** Observe the Future, then answer"));
        assertTrue(futureProtocol.contains("return observeValueForContinuation(a, future(a));"));
        assertTrue(futureProtocol.contains(
                "observeValueForContinuation(activation, observed);\n        return normalResult;"));
        assertTrue(observation.contains("observeValueForIoOperationContinuation("));
        assertTrue(observation.contains("observeValueForIoReleaseContinuation("));
        assertTrue(observation.contains("ProtosHostEntrySuspension.awaitFuture(activation, observed)"));
        assertTrue(observation.contains("ProtosActorBootstrapSuspension.awaitFuture(activation, observed)"));
        assertTrue(observation.contains("observed.observeValueForContinuationForRuntime("));
        assertTrue(observation.contains("ProtosBytecodeTaskExecution.awaitInForeignCallback("));
        assertTrue(observation.contains("a Task without a stack-preserving thread cannot suspend"));
        int previous = -1;
        for (String selection : List.of(
                "activation.deferredCPrimeOperationForRuntime()",
                "activation.deferredCPrimeReleaseForRuntime()",
                "ProtosHostEntrySuspension.suspendible(activation)",
                "ProtosActorBootstrapSuspension.suspendible(activation)",
                "observed.observeValueForContinuationForRuntime(")) {
            int position = observation.indexOf(selection);
            assertTrue(position > previous, () -> "missing or reordered Future observation: " + selection);
            previous = position;
        }
        // I217: the observation completes in place; no completion mapping remains.
        assertFalse(futureProtocol.contains("afterSuccessfulChild"));
    }

    @Test
    void finalSemanticConformanceEvidenceRemainsPresent() {
        List<String> required =
                List.of(
                        "execution/compiler/dispatch/ProtosPerf006B2D3BSelectedStandardObjectCallIntrinsicTest.java",
                        "execution/compiler/dispatch/ProtosPerf006B2D4AComposedCallTargetTest.java",
                        "execution/compiler/dispatch/ProtosPerf006B2D4BComposedSendReceiverTest.java",
                        "execution/compiler/control/ProtosPerf006B3CSuspensionCapableNativeLeafTest.java",
                        "execution/compiler/control/ProtosPerf006B3EStandardFutureValueCPrimeTest.java",
                        "execution/compiler/architecture/ProtosPerf006B4CStructuredEnsureTest.java",
                        "execution/compiler/architecture/ProtosPerf006B4DErrorHandlersTest.java",
                        "execution/compiler/control/ProtosPerf006B4ECancellationUnwindTest.java",
                        "execution/compiler/control/ProtosPerf006B4FStructuredWhileTest.java",
                        "execution/compiler/closures/ProtosPerf006B4GControlUnwindClosureTest.java",
                        "execution/compiler/closures/ProtosPerf006B6A6A1TaskOwnedClosureDispatchTest.java",
                        "runtime/ProtosPerf006B6A6A2TaskTerminalLifecycleTest.java",
                        "runtime/ProtosPerf006B6A6A3ActorGroupLifecycleIntegrationTest.java",
                        "execution/protocols/modules/ProtosStandardFutureProtocolTest.java",
                        "runtime/ProtosIoLifecycleTest.java");

        for (String relative : required) {
            assertTrue(
                    Files.exists(TEST.resolve(relative)),
                    () -> "missing retained PERF006-B conformance evidence: " + relative);
        }

        assertFalse(
                Files.exists(TEST.resolve("execution/ProtosEvaluatorSuspensionBridgeTest.java")));
        assertFalse(
                Files.exists(TEST.resolve("runtime/ProtosWhileReplayCompactionTest.java")));
    }

    private static String readMain(String relative) throws IOException {
        return Files.readString(MAIN.resolve(relative));
    }

    private static String allJavaUnder(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            List<Path> javaFiles =
                    paths.filter(path -> path.toString().endsWith(".java"))
                            .sorted()
                            .collect(Collectors.toList());
            StringBuilder combined = new StringBuilder();
            for (Path path : javaFiles) {
                combined.append(Files.readString(path)).append('\n');
            }
            return combined.toString();
        }
    }
}
