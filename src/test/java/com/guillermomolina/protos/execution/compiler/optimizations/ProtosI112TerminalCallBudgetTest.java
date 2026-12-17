/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE.
 * A COPY OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT"
 * ACCOMPANYING THE CONTENTS OF THIS FILE.
 */

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.truffle.api.debug.DebuggerSession;
import com.oracle.truffle.api.debug.Debugger;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * I112 / PLAT062-T physical acceptance.
 *
 * Counts every materialized Truffle Bytecode DSL instruction, including
 * branches, returns, cleanup and instrumentation. No execution-prefix
 * filtering, operation-name filtering or argument removal is permitted.
 *
 * PLAT067-B: every Context uses the one proof-optimized lowering. The
 * census is taken without and with an attached Truffle debugger session,
 * before any instrumentation is activated, and both must be identical.
 *
 * The source-root group is enumerated independently of the invocation
 * result. An auxiliary root in that group is an acceptance failure.
 */
final class ProtosI112TerminalCallBudgetTest {

    private static final Path CORE =
            Path.of("protos", "lib", "core");

    private static final String IDENTITY = """
            identity: (value) => { value }
            identity(1)
            """;

    private static final String NESTED = """
            identity: (value) => { value }
            run: () => { identity(1) }
            run()
            """;

    private static final String LEXICAL_C1 = """
            run: () => {
                identity: (value) => { value }
                identity(1)
            }
            run()
            """;

    private static final String FACTORIAL_RUN = """
            factorial: (n) => {
                result: 1

                (n > 1).ifTrue() {
                    result = n * factorial(n - 1)
                }

                result
            }

            run: () => { factorial(20) }
            run()
            """;

    /** PLAT062-T design target: 15 enumerated FULL instructions plus one of margin. */
    private static final int TARGET_IDENTITY_FULL = 16;

    /** I112 acceptance ceiling; exceeding it is unacceptable while tuning the target. */
    private static final int CEILING_IDENTITY_FULL = 17;

    /** Physical prepared-call protocol that a terminal root must not contain. */
    private static final List<String> PREPARED_PROTOCOL = List.of(
            "c.IsPreparedClosureInvocation",
            "c.EnterStraightLineSourceCall",
            "c.EnterClosureCall",
            "c.IsContinuationForCall",
            "c.ResumeContinuation",
            "c.FinishClosureCall",
            "c.RequiresStructuredDispatch",
            "c.SuspendSourceFrame");

    @Test
    void normalIdentityMeetsTheTerminalFullInstructionTarget()
            throws Exception {

        try (Harness harness =
                     new Harness(false)) {

            harness.run(() -> {
                Census census = census(
                        IDENTITY, "identity-normal", 2);

                assertEquals(
                        2,
                        census.roots().size(),
                        "Module and identity must be the only source roots");

                boolean ceilingExceeded =
                        census.total() > CEILING_IDENTITY_FULL;
                System.out.println(
                        "I112_TARGET_FULL=" + TARGET_IDENTITY_FULL
                                + " I112_CEILING_FULL=" + CEILING_IDENTITY_FULL
                                + " I112_CEILING_EXCEEDED=" + ceilingExceeded);

                assertTrue(
                        !ceilingExceeded,
                        () -> "I112 acceptance ceiling exceeded (unacceptable): "
                                + census.total()
                                + " > " + CEILING_IDENTITY_FULL
                                + "\n" + census.fullReport());

                assertTrue(
                        census.total() <= TARGET_IDENTITY_FULL,
                        () -> "I112 physical target missed: "
                                + census.total()
                                + " > " + TARGET_IDENTITY_FULL
                                + "\n" + census.fullReport());

                List<String> module = census.signatures().get(0);
                List<String> identity = census.signatures().get(1);
                for (String required : List.of(
                        "c.EnterRoot",
                        "c.MaterializeCurrentClosure",
                        "c.CreateDiscardedModuleBinding",
                        "c.ReadGlobal",
                        "c.CallUnaryMethod",
                        "c.EpilogForReturn")) {
                    assertTrue(
                            names(module).contains(required),
                            () -> required + " missing in module\n" + census.fullReport());
                }
                for (String forbidden : List.of(
                        "c.InstallFrameLexicalAuthority",
                        "c.CreateCurrentLocalSlot",
                        "c.CurrentActivation",
                        "c.CurrentCallerReference",
                        "c.Lookup",
                        "c.MaterializePrimitiveNumericCarrier")) {
                    assertTrue(
                            !names(module).contains(forbidden),
                            () -> forbidden + " in module\n" + census.fullReport());
                }
                for (String required : List.of(
                        "c.EnterRoot",
                        "c.CopySuppliedArguments",
                        "load.local",
                        "c.EpilogForReturn")) {
                    assertTrue(
                            names(identity).contains(required),
                            () -> required + " missing in identity\n" + census.fullReport());
                }
                // The module creation must consume the captured
                // Closure directly. No intermediate local or discarded
                // expression result is permitted on this compact path.
                for (String redundant : List.of(
                        "store.local",
                        "load.local",
                        "c.CurrentActivation",
                        "c.CreateCurrentLocalSlot",
                        "c.DiscardValue")) {
                    assertEquals(
                            0L,
                            names(module).stream()
                                    .filter(redundant::equals)
                                    .count(),
                            () -> redundant + " in module\n"
                                    + census.fullReport());
                }
                assertEquals(
                        1L,
                        count(names(module), "c.CreateDiscardedModuleBinding"),
                        () -> "exactly one checked module creation\n"
                                + census.fullReport());

                for (List<String> signature : census.signatures()) {
                    for (String entry : signature) {
                        String name = entry.split(" ", 2)[0];
                        assertTrue(
                                !PREPARED_PROTOCOL.contains(name),
                                () -> name + " in a terminal root\n"
                                        + census.fullReport());
                    }
                }

                assertInteger(
                        1,
                        census.module().getCallTarget().call(
                                harness.moduleActivation()));
            });
        }
    }

    @Test
    void attachedDebuggerIdentityHasTheSameCompleteCensus()
            throws Exception {

        List<Census> censuses = new ArrayList<>();
        for (boolean debugger : new boolean[] {false, true}) {
            try (Harness harness = new Harness(debugger)) {
                harness.run(() -> {
                    Census census = census(
                            IDENTITY, debugger ? "identity-debugger" : "identity-plain", 2);

                    assertEquals(2, census.roots().size());
                    assertInteger(
                            1,
                            census.module().getCallTarget().call(
                                    harness.moduleActivation()));
                    censuses.add(census);
                });
            }
        }

        // PLAT067-B: attaching a debugger selects no other lowering.
        assertEquals(censuses.get(0).signatures(), censuses.get(1).signatures());
        assertEquals(censuses.get(0).total(), censuses.get(1).total());
    }

    @Test
    void nestedInvocationHasIndependentCompleteRootCensus()
            throws Exception {

        try (Harness harness =
                     new Harness(false)) {

            harness.run(() -> {
                Census census = census(
                        NESTED, "nested-normal", 3);

                assertEquals(
                        3,
                        census.roots().size(),
                        "Expected module, identity and run roots");

                assertInteger(
                        1,
                        census.module().getCallTarget().call(
                                harness.moduleActivation()));
            });
        }
    }

    /**
     * PERF042 / PLAT066-C: a terminal C1 call of a lexical Closure binding
     * keeps the callee's physical root; the caller holds one terminal
     * operation and no inline copy of the callee body.
     */
    @Test
    void lexicalC1TerminalCallKeepsPhysicalCalleeWithoutInlineBody()
            throws Exception {

        try (Harness harness =
                     new Harness(false)) {

            harness.run(() -> {
                Census census = census(
                        LEXICAL_C1, "lexical-c1-normal", 3);

                assertEquals(3, census.roots().size(), census.fullReport());

                List<Integer> runs = new ArrayList<>();
                for (int index = 1; index < census.roots().size(); index++) {
                    if (count(names(census.signatures().get(index)), "c.CallUnaryMethod") == 1) {
                        runs.add(index);
                    }
                }
                assertEquals(1, runs.size(), () -> "one run root\n" + census.fullReport());
                int runIndex = runs.get(0);
                // The remaining non-module root is identity's own physical root.
                int identityIndex = runIndex == 1 ? 2 : 1;

                List<String> run = names(census.signatures().get(runIndex));
                List<String> identity = names(census.signatures().get(identityIndex));
                for (String required : List.of(
                        "c.CopySuppliedArguments",
                        "load.local")) {
                    assertTrue(
                            identity.contains(required),
                            () -> required + " missing in identity\n" + census.fullReport());
                }
                for (String forbidden : List.of(
                        "PrepareInlineClosureLiteralCall",
                        "AdmitsInlineClosureLiteralCall",
                        "LoadInlineClosureArgument",
                        "BindInlineClosureFrameParameter",
                        "ReadInlineFrameLocal",
                        "LoadInlineLiteralFallbackCall")) {
                    assertEquals(
                            0,
                            run.stream().filter(name -> name.contains(forbidden)).count(),
                            () -> forbidden + " in run\n" + census.fullReport());
                }
                for (String forbidden : List.of(
                        "c.IsPreparedClosureInvocation",
                        "c.EnterNestedStructuredDispatch",
                        "c.ResumeContinuation",
                        "c.SuspendSourceFrame")) {
                    assertTrue(
                            !run.contains(forbidden),
                            () -> forbidden + " in run\n" + census.fullReport());
                }

                assertInteger(
                        1,
                        census.module().getCallTarget().call(
                                harness.moduleActivation()));

                System.out.println("PERF042_RUN_PHYSICAL_CALL=PASS");
                System.out.println("PERF042_RUN_INLINE_BODY_IN_LOWERER=ABSENT");
                System.out.println("PERF042_RUN_TERMINAL_OPERATION=CallUnaryMethod");
            });
        }
    }

    /**
     * I115 / PLAT066-C: {@code identity} reads only its own parameter, so
     * its creation does not capture {@code run}'s context
     * (no free cell bindings). {@code run} then installs no frame
     * authority and keeps {@code identity} in an ordinary Bytecode DSL local
     * (store.local / load.local) on its compact path.
     */
    @Test
    void lexicalC1RunKeepsIdentityInAnOrdinaryLocal()
            throws Exception {

        try (Harness harness =
                     new Harness(false)) {

            harness.run(() -> {
                Census census = census(
                        LEXICAL_C1, "lexical-c1-ordinary-local", 3);

                List<Integer> runs = new ArrayList<>();
                for (int index = 1; index < census.roots().size(); index++) {
                    if (count(names(census.signatures().get(index)), "c.CallUnaryMethod") == 1) {
                        runs.add(index);
                    }
                }
                assertEquals(1, runs.size(), () -> "one run root\n" + census.fullReport());
                int runIndex = runs.get(0);
                int identityIndex = runIndex == 1 ? 2 : 1;
                List<String> run = names(census.signatures().get(runIndex));
                List<String> identity = names(census.signatures().get(identityIndex));

                assertEquals(
                        1,
                        count(run, "c.CallUnaryMethod"),
                        () -> "one terminal call in run\n" + census.fullReport());
                for (String forbidden : List.of(
                        "c.InstallFrameLexicalAuthority",
                        "c.CurrentActivation")) {
                    assertTrue(
                            !run.contains(forbidden),
                            () -> forbidden + " in run\n" + census.fullReport());
                }
                assertEquals(
                        1,
                        run.stream().filter(ProtosI112TerminalCallBudgetTest::isPlainStoreLocal).count(),
                        () -> "one store.local in run\n" + census.fullReport());
                assertEquals(
                        1,
                        run.stream().filter(ProtosI112TerminalCallBudgetTest::isPlainLoadLocal).count(),
                        () -> "one load.local in run\n" + census.fullReport());
                for (String absent : List.of(
                        "c.IsCompactLocalFrame",
                        "c.CreateCurrentFrameLocal",
                        "c.ReadRootFrameLocal")) {
                    assertEquals(
                            0,
                            count(run, absent),
                            () -> absent + " in run\n" + census.fullReport());
                }
                assertEquals(
                        1,
                        count(run, "c.MaterializeCurrentClosure"),
                        () -> "one Closure creation in run\n" + census.fullReport());
                assertTrue(
                        !run.contains("c.CopySuppliedArguments"),
                        () -> "identity body copied into run\n" + census.fullReport());
                assertTrue(
                        identity.contains("c.CopySuppliedArguments"),
                        () -> "identity keeps its own root\n" + census.fullReport());

                assertInteger(
                        1,
                        census.module().getCallTarget().call(
                                harness.moduleActivation()));
            });
        }
    }

    private static boolean isPlainStoreLocal(String name) {
        return name.startsWith("store.local") && !name.contains(".mat");
    }

    private static boolean isPlainLoadLocal(String name) {
        return name.startsWith("load.local") && !name.contains(".mat");
    }

    /**
     * I115-R6 (experimental): {@code run} reads the module-owned
     * {@code factorial} with one {@code ReadGlobal}:
     * no captured owner selection, no conditional
     * bytecode and no caller materialization.
     */
    @Test
    void factorialRunUsesOneModuleGlobalReadAndSixFullInstructions()
            throws Exception {

        try (Harness harness =
                     new Harness(false)) {

            harness.run(() -> {
                // I115-H3: the factorial ifTrue callback is integrated into
                // the factorial root; the group has three physical roots.
                Census census = census(
                        FACTORIAL_RUN, "i115-r6-factorial-run", 3);

                List<Integer> runs = new ArrayList<>();
                for (int index = 1; index < census.roots().size(); index++) {
                    if (census.roots().get(index).getSourceSection() != null
                            && census.roots().get(index).getSourceSection()
                                    .getCharacters().toString()
                                    .contains("factorial(20)")) {
                        runs.add(index);
                    }
                }
                assertEquals(1, runs.size(), () -> "one run root\n" + census.fullReport());
                List<String> run = names(census.signatures().get(runs.get(0)));

                assertEquals(
                        List.of(
                                "c.EnterRoot",
                                "c.ReadGlobal",
                                "load.constant",
                                "c.CallUnaryMethod",
                                "c.EpilogForReturn",
                                "return"),
                        run,
                        () -> "run physical sequence\n" + census.fullReport());
                assertEquals(6, run.size(), () -> "run FULL count\n" + census.fullReport());
                assertEquals(
                        1,
                        count(run, "c.ReadGlobal"),
                        () -> "one ReadGlobal in run\n" + census.fullReport());
                for (String absent : List.of(
                        "c.SelectCapturedMaterializedOwnerFrameAtRoot",
                        "c.IsCapturedOwnerFrameSelected",
                        "c.ReadCapturedFallbackAtRoot",
                        "store.local",
                        "load.local.mat",
                        "branch",
                        "branch.false",
                        "merge.conditional",
                        "c.CurrentActivation",
                        "c.CurrentCallerReference")) {
                    assertEquals(
                            0,
                            count(run, absent),
                            () -> absent + " in run\n" + census.fullReport());
                }

                assertInteger(
                        2432902008176640000L,
                        census.module().getCallTarget().call(
                                harness.moduleActivation()));
            });
        }
    }

    private static int count(List<String> names, String name) {
        return (int) names.stream().filter(name::equals).count();
    }

    private static Census census(
            String program,
            String name,
            int expectedSourceRoots) {

        Source source = Source.newBuilder(
                        ProtosLanguage.ID,
                        program,
                        "i112-" + name + ".protos")
                .build();

        RootCallTarget target = assertInstanceOf(
                RootCallTarget.class,
                ProtosLanguageContext.current().parsePublic(source));

        ProtosBytecodeRootNode module =
                assertInstanceOf(
                        ProtosBytecodeRootNode.class,
                        target.getRootNode());

        /*
         * The physical census is BytecodeConfig.DEFAULT, the configuration
         * every Context executes. ensureComplete() would materialize instrumentation
         * (trace.instruction, tag.enter/leave), which is not part of that
         * physical program; only source information is requested here.
         */
        module.getRootNodes().ensureSourceInformation();

        List<ProtosBytecodeRootNode> roots =
                module.getRootNodes().getNodes().stream()
                        .map(ProtosBytecodeRootNode.class::cast)
                        .toList();

        List<List<String>> signatures = new ArrayList<>();
        int total = 0;

        StringBuilder report = new StringBuilder();

        report.append("I112_CASE=").append(name).append('\n');
        report.append("I112_CONFIG=")
                .append("BytecodeConfig.DEFAULT; single lowering (PLAT067-B)")
                .append('\n');
        report.append("I112_ROOT_COUNT=")
                .append(roots.size())
                .append('\n');

        for (int rootIndex = 0; rootIndex < roots.size(); rootIndex++) {
            ProtosBytecodeRootNode root = roots.get(rootIndex);

            List<String> signature = fullSignature(root);
            signatures.add(signature);
            total += signature.size();

            report.append("I112_ROOT_INDEX=")
                    .append(rootIndex)
                    .append('\n');

            report.append("I112_ROOT_NAME=")
                    .append(root)
                    .append('\n');

            report.append("I112_ROOT_SOURCE=")
                    .append(root.getSourceSection())
                    .append('\n');

            report.append("I112_ROOT_TIER=")
                    .append(root.getBytecodeNode().getTier())
                    .append('\n');

            report.append("I112_ROOT_FULL_COUNT=")
                    .append(signature.size())
                    .append('\n');

            for (int instructionIndex = 0;
                    instructionIndex < signature.size();
                    instructionIndex++) {

                report.append("I112_INSTRUCTION[")
                        .append(rootIndex)
                        .append("][")
                        .append(instructionIndex)
                        .append("]=")
                        .append(signature.get(instructionIndex))
                        .append('\n');
            }
        }

        report.append("I112_TOTAL_FULL=")
                .append(total)
                .append('\n');

        report.append("I112_EXPECTED_SOURCE_ROOTS=")
                .append(expectedSourceRoots)
                .append('\n');

        report.append("I112_EXTRA_GROUP_ROOTS=")
                .append(Math.max(0, roots.size() - expectedSourceRoots))
                .append('\n');

        System.out.print(report);

        assertEquals(
                expectedSourceRoots,
                roots.size(),
                "Unexpected root topology:\n" + report);

        assertSame(
                module,
                roots.get(0),
                "The first group root must be the module");

        return new Census(
                module,
                roots,
                signatures,
                total,
                report.toString());
    }

    private static List<String> fullSignature(
            ProtosBytecodeRootNode root) {

        List<String> entries = new ArrayList<>();

        for (Instruction instruction :
                root.getBytecodeNode().getInstructionsAsList()) {

            StringBuilder entry =
                    new StringBuilder(ProtosInstructionNames.of(instruction));

            for (Instruction.Argument argument :
                    instruction.getArguments()) {

                entry.append(' ')
                        .append(argument.getName())
                        .append(':')
                        .append(argument.getKind())
                        .append('=')
                        .append(operand(argument));
            }

            entries.add(entry.toString());
        }

        return List.copyOf(entries);
    }

    private static List<String> names(List<String> signature) {
        return signature.stream().map(entry -> entry.split(" ", 2)[0]).toList();
    }

    private static String operand(
            Instruction.Argument argument) {

        return switch (argument.getKind()) {

            case CONSTANT -> constant(argument.asConstant());

            case BYTECODE_INDEX ->
                    Integer.toString(argument.asBytecodeIndex());

            case INTEGER ->
                    Integer.toString(argument.asInteger());

            case LOCAL_INDEX ->
                    Integer.toString(argument.asLocalIndex());

            case LOCAL_OFFSET ->
                    Integer.toString(argument.asLocalOffset());

            case TAG_NODE ->
                    argument.asTagNode() == null
                            ? "no-tag-node"
                            : argument.asTagNode()
                                    .getTags()
                                    .stream()
                                    .map(Class::getName)
                                    .sorted()
                                    .toList()
                                    .toString();

            case NODE_PROFILE, BRANCH_PROFILE -> "profile";
        };
    }

    private static String constant(Object value) {

        if (value == null) {
            return "host-null";
        }

        if (value instanceof Number
                || value instanceof String
                || value instanceof Boolean) {

            return value.getClass().getName()
                    + "(" + value + ")";
        }

        if (value instanceof Class<?> type) {
            return "Class(" + type.getName() + ")";
        }

        return "Metadata(" + value.getClass().getName() + ")";
    }

    private static void assertInteger(
            long expected,
            Object result) {

        assertEquals(
                Long.toString(expected),
                ProtosNumericValueSupport.integerDecimalText(result));
    }

    private record Census(
            ProtosBytecodeRootNode module,
            List<ProtosBytecodeRootNode> roots,
            List<List<String>> signatures,
            int total,
            String fullReport) {
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    private static final class Harness implements AutoCloseable {

        private final Context context;
        private final DebuggerSession debugger;
        private ProtosPrelude prelude;

        /** With {@code debugger}, a Truffle debugger session is attached to the Engine first. */
        Harness(boolean debugger) {

            context = Context.newBuilder(ProtosLanguage.ID).build();
            this.debugger =
                    debugger
                            ? Debugger.find(context.getEngine()).startSession(event -> {})
                            : null;
            context.initialize(ProtosLanguage.ID);
        }

        void run(Action action) throws Exception {

            context.enter();

            try {
                if (prelude == null) {
                    prelude = new ProtosCoreBootstrap().bootstrap(CORE);
                }

                action.run();

            } finally {
                context.leave();
            }
        }

        ProtosActivation moduleActivation() {
            return prelude.newModuleActivation();
        }

        @Override
        public void close() {
            if (debugger != null) {
                debugger.close();
            }
            context.close();
        }
    }
}
