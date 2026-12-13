package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.Instruction;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * I109-A / PLAT063-C acceptance of materialized C-prime bytecode.
 *
 * <p>Unlike source-emission assertions, this oracle builds the
 * actual untagged C-prime root through Truffle Bytecode DSL and
 * inspects its materialized instruction sequence.
 *
 * <p>No guest callback needs to execute to verify the physical
 * number and identity of the emitted operations.
 */
final class ProtosI109ABytecodeMaterializationTest {

    /**
     * I113: the local each sequence. The phase operations are shared by
     * every structured protocol, so they are counted within the local each
     * branch, which the dispatcher emits before the foreign each branch.
     */
    private static final String[] LOCAL_EACH_OPERATIONS = {
        "IsStructuredLocalEach",
        "PrepareStructuredLocalEach",
        "StructuredHasNext",
        "StructuredPrepareChildCall",
        "StructuredAdvance",
        "StructuredFinish"
    };

    private static final String[] OLD_FAMILIES = {
        "Array",
        "Bytes",
        "Environment",
        "IdentityMap",
        "Map"
    };

    private static List<String> materializedInstructions(
            ProtosBuiltinDeclaration declaration) {
        var roots = ProtosBytecodeRootNodeGen.create(
                null,
                BytecodeConfig.DEFAULT,
                builder -> {
                    builder.beginRoot();
                    builder.beginBlock();

                    BytecodeLocal result =
                            builder.createLocal("result", null);
                    BytecodeLocal preparedCall =
                            builder.createLocal("preparedCall", null);
                    BytecodeLocal childResult =
                            builder.createLocal("childResult", null);
                    BytecodeLocal resumeValue =
                            builder.createLocal("resumeValue", null);

                    builder.beginStoreLocal(preparedCall);
                    builder.emitLoadArgument(0);
                    builder.endStoreLocal();

                    ProtosStructuredDispatchLowerer
                            .emitStructuredInvocationForRuntime(
                                    builder,
                                    declaration,
                                    result,
                                    preparedCall,
                                    childResult,
                                    resumeValue);

                    builder.beginReturn();
                    builder.emitLoadLocal(result);
                    builder.endReturn();

                    builder.endBlock();
                    builder.endRoot();
                });

        roots.ensureComplete();

        var instructions = roots.getNode(0)
                .getBytecodeNode()
                .getInstructionsAsList();

        for (Instruction instruction : instructions) {
            String name = instruction.getName();

            if (matchesOperation(name, "IsStructuredLocalEach")
                    || matchesOperation(name, "PrepareStructuredLocalEach")) {
                var constants = instruction.getArguments().stream()
                        .filter(argument ->
                                argument.getKind() == Instruction.Argument.Kind.CONSTANT)
                        .map(Instruction.Argument::asConstant)
                        .filter(ProtosBuiltinDeclaration.class::isInstance)
                        .toList();

                assertEquals(List.of(declaration), constants,
                        "The physical bytecode must select exactly its own declaration: "
                                + instruction);
            }
        }

        return instructions.stream()
                .map(Instruction::getName)
                .toList();
    }

    /**
     * Exact operation match: shared I113 names are prefixes of one another
     * (for example {@code StructuredFinish} and
     * {@code StructuredFinishWithChildResult}).
     */
    private static boolean matchesOperation(
            String instructionName,
            String operation) {
        return java.util.regex.Pattern.compile(
                        "(^|\\.)" + java.util.regex.Pattern.quote(operation) + "($|[$#_\\[])",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(instructionName)
                .find();
    }

    private static long countOperation(
            List<String> instructions,
            String operation) {
        return instructions.stream()
                .filter(name -> matchesOperation(name, operation))
                .count();
    }

    private static int position(
            List<String> instructions,
            String operation) {
        for (int index = 0; index < instructions.size(); index++) {
            if (matchesOperation(instructions.get(index), operation)) {
                return index;
            }
        }
        return -1;
    }

    private static String relevantInstructions(
            List<String> instructions) {
        return instructions.stream()
                .filter(name -> {
                    String lower = name.toLowerCase(java.util.Locale.ROOT);
                    return lower.contains("each")
                            || lower.contains("foreign")
                            || lower.contains("mapreadlookup");
                })
                .toList()
                .toString();
    }

    private static String expectedAdmission(ProtosBuiltinDeclaration declaration) {
        return switch (declaration) {
            case STANDARD_MAP_PROTOCOL_STANDARD_MATCH -> "IsStructuredMapMatch";
            case STANDARD_OBJECT_PROTOCOL_STANDARD_CASE_OF -> "IsStructuredCaseOf";
            case STANDARD_ARRAY_PROTOCOL_STANDARD_MATCH,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_TRUE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_WHILE_FALSE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_TRUE,
                    STANDARD_OBJECT_PROTOCOL_STANDARD_UNTIL_FALSE -> "IsStructuredChildOutcomeSequence";
            case STANDARD_OBJECT_PROTOCOL_STANDARD_CALL -> "IsStructuredObjectCall";
            case IMPORT_BRIDGE_EXECUTE -> "IsStructuredImportCall";
            case STANDARD_OBJECT_PROTOCOL_STANDARD_ENSURE -> "IsStructuredEnsure";
            case STANDARD_ERROR_PROTOCOL_HANDLE -> "IsStructuredErrorHandler";
            case BOOLEAN_AND,
                    BOOLEAN_OR,
                    BOOLEAN_IF_TRUE,
                    BOOLEAN_IF_FALSE,
                    BOOLEAN_IF_TRUE_IF_FALSE -> "IsStructuredBoolean";
            case STANDARD_ARRAY_PROTOCOL_STANDARD_EACH,
                    STANDARD_BYTES_PROTOCOL_STANDARD_EACH,
                    STANDARD_STRING_PROTOCOL_STANDARD_EACH,
                    VECTOR_EACH,
                    MATRIX_EACH,
                    STANDARD_ENVIRONMENT_PROTOCOL_STANDARD_EACH,
                    STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_EACH,
                    STANDARD_MAP_PROTOCOL_STANDARD_EACH -> "IsStructuredLocalEach";
            case FOREIGN_PROJECTED_OPERATIONS_EACH -> "IsStructuredForeignEach";
            case STANDARD_IDENTITY_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT -> "IsStructuredIdentityMapAtIfAbsent";
            case STANDARD_MAP_PROTOCOL_STANDARD_AT,
                    STANDARD_MAP_PROTOCOL_STANDARD_CONTAINS_KEY,
                    STANDARD_MAP_PROTOCOL_STANDARD_AT_IF_ABSENT -> "IsStructuredMapReadLookup";
            case STANDARD_MAP_PROTOCOL_STANDARD_AT_PUT -> "IsStructuredMapAtPut";
            case STANDARD_MAP_PROTOCOL_STANDARD_REMOVE -> "IsStructuredMapRemove";
            default -> throw new AssertionError(declaration);
        };
    }

    @Test
    void eachDeclarationMaterializesOnlyItsOwnStructuredRegion() {
        var declarations = ProtosTaskCPrimeEntryExecution.structuredDeclarations();
        assertEquals(31, declarations.size());
        assertEquals(31, new java.util.HashSet<>(declarations).size());
        String[] admissions = {
            "IsStructuredMapMatch",
            "IsStructuredCaseOf",
            "IsStructuredChildOutcomeSequence",
            "IsStructuredObjectCall",
            "IsStructuredImportCall",
            "IsStructuredEnsure",
            "IsStructuredErrorHandler",
            "IsStructuredBoolean",
            "IsStructuredLocalEach",
            "IsStructuredForeignEach",
            "IsStructuredIdentityMapAtIfAbsent",
            "IsStructuredMapReadLookup",
            "IsStructuredMapAtPut",
            "IsStructuredMapRemove"
        };

        for (ProtosBuiltinDeclaration declaration : declarations) {
            List<String> instructions = materializedInstructions(declaration);
            assertFalse(instructions.isEmpty());

            String expected = expectedAdmission(declaration);
            for (String admission : admissions) {
                assertEquals(
                        expected.equals(admission) ? 1L : 0L,
                        countOperation(instructions, admission),
                        declaration + ": " + admission);
            }

            assertEquals(0, countOperation(instructions, "IsStructuredCall"));
            assertEquals(0, countOperation(instructions, "PrepareStructuredCall"));

            for (String family : OLD_FAMILIES) {
                for (String operation : List.of(
                        "IsStructured" + family + "EachCall",
                        "PrepareStructured" + family + "EachCall",
                        "Structured" + family + "EachHasNext",
                        "AdvanceStructured" + family + "Each",
                        "FinishStructured" + family + "Each")) {
                    assertEquals(0, countOperation(instructions, operation),
                            declaration + ": legacy operation " + operation);
                }
            }

            if (expected.equals("IsStructuredLocalEach")) {
                for (String operation : LOCAL_EACH_OPERATIONS) {
                    assertEquals(1, countOperation(instructions, operation),
                            declaration + ": " + operation);
                }

                String[] sequence = {
                    "PrepareStructuredLocalEach",
                    "StructuredHasNext",
                    "StructuredPrepareChildCall",
                    "StructuredAdvance",
                    "StructuredFinish"
                };

                int previous = -1;
                for (String operation : sequence) {
                    int current = position(instructions, operation);
                    assertTrue(current > previous,
                            declaration + ": missing or reordered " + operation);
                    previous = current;
                }
            }
        }
    }
}
