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

import com.guillermomolina.protos.runtime.ProtosTask;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import java.util.Objects;

/**
 * Backend-private B6B entry root for one already-prepared Task-owned call.
 *
 * <p>I115: the root owns no semantic dispatch policy. Argument 0 is the
 * activation of a structured standard native and argument 1 its
 * {@link ProtosPreparedCalls.StructuredNativeInvocation} state; it is entered
 * only by {@link ProtosBuiltinCallRootNode}. Every callback the structured
 * protocol makes goes through the shared dispatcher; its suspensions compose
 * through this root's own Bytecode DSL continuation.
 */
final class ProtosTaskCPrimeEntryExecution {
    static final class Plan {
        private final RootCallTarget target;

        private Plan(RootCallTarget target) {
            this.target = Objects.requireNonNull(target, "target");
        }

        RootCallTarget target() {
            return target;
        }
    }

    private ProtosTaskCPrimeEntryExecution() {}

    static Plan planForEnteredContext(ProtosBuiltinDeclaration declaration) {
        ProtosLanguageContext context =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null) {
            throw new IllegalStateException(
                    "Task C-prime entry requires an entered Protos Context");
        }
        return context.taskCPrimeEntryPlanForRuntime(declaration);
    }

    /**
     * The language-owned structured-protocol root, entered with {@code
     * (activation, structured)}; it keeps ownership of the protocol's
     * regions, cleanup and finish.
     */
    static RootCallTarget structuredDispatchTargetForEnteredContext(
            ProtosBuiltinDeclaration declaration) {
        return planForEnteredContext(declaration).target();
    }

    private static final java.util.List<ProtosBuiltinDeclaration> STRUCTURED_DECLARATIONS =
            java.util.List.of(
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_MATCH,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_CASE_OF,
                ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_MATCH,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_TRUE,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_FALSE,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_TRUE,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_FALSE,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_CALL,
                ProtosBuiltinDeclaration.IMPORT_BRIDGE_EXECUTE,
                ProtosBuiltinDeclaration.STANDARD_OBJECT_PROTOCOL_STANDARD_ENSURE,
                ProtosBuiltinDeclaration.STANDARD_ERROR_PROTOCOL_HANDLE,
                ProtosBuiltinDeclaration.BOOLEAN_AND,
                ProtosBuiltinDeclaration.BOOLEAN_OR,
                ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE,
                ProtosBuiltinDeclaration.BOOLEAN_IF_FALSE,
                ProtosBuiltinDeclaration.BOOLEAN_IF_TRUE_IF_FALSE,
                ProtosBuiltinDeclaration.STANDARD_ARRAY_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.STANDARD_BYTES_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.VECTOR_EACH,
                ProtosBuiltinDeclaration.MATRIX_EACH,
                ProtosBuiltinDeclaration.STANDARD_ENVIRONMENT_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_EACH,
                ProtosBuiltinDeclaration.FOREIGN_PROJECTED_OPERATIONS_EACH,
                ProtosBuiltinDeclaration.STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_CONTAINS_KEY,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_AT_PUT,
                ProtosBuiltinDeclaration.STANDARD_MAP_PROTOCOL_STANDARD_REMOVE);

    static java.util.List<ProtosBuiltinDeclaration> structuredDeclarations() {
        return STRUCTURED_DECLARATIONS;
    }

    static boolean isStructuredDeclaration(ProtosBuiltinDeclaration declaration) {
        return structuredDeclarations().contains(declaration);
    }

    static Plan createPlan(
            ProtosLanguage language,
            ProtosBuiltinDeclaration declaration) {
        Objects.requireNonNull(language, "language");

        BytecodeRootNodes<ProtosBytecodeRootNode> roots =
                ProtosBytecodeRootNodeGen.create(
                        language,
                        BytecodeConfig.DEFAULT,
                        builder -> {
                            builder.beginRoot();

                            BytecodeLocal structured =
                                    builder.createLocal("structuredNativeInvocation", null);
                            BytecodeLocal result =
                                    builder.createLocal("taskEntryResult", null);
                            BytecodeLocal childResult =
                                    builder.createLocal("taskEntryChildResult", null);
                            BytecodeLocal resumeValue =
                                    builder.createLocal("taskEntryResumeValue", null);

                            builder.beginStoreLocal(structured);
                            builder.emitLoadArgument(1);
                            builder.endStoreLocal();

                            ProtosStructuredDispatchLowerer.emitStructuredInvocationForRuntime(
                                    builder,
                                    declaration,
                                    result,
                                    structured,
                                    childResult,
                                    resumeValue);

                            builder.beginReturn();
                            builder.emitLoadLocal(result);
                            builder.endReturn();

                            builder.endRoot();
                        });

        return new Plan(roots.getNode(0).getCallTarget());
    }
}
