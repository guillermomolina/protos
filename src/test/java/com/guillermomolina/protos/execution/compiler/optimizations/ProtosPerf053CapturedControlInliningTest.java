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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosFutureValue;
import com.guillermomolina.protos.runtime.ProtosNullValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.TagTree;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * PERF053: a contextual control callback that owns bindings initialized by
 * an indexed read, and that contains a further contextual control reading
 * those bindings, runs inline in its method's physical root. The motivating
 * method is the unchanged source cursor {@code peek}; three reduced shapes
 * isolate indexed initialization and nested control. Escaping Closures
 * retain their captured scope without requiring a physical control callback
 * root, and every shape keeps its observable behavior.
 */
final class ProtosPerf053CapturedControlInliningTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    private static final String METHOD_START = "result: -1";
    private static final List<String> ABSENT_IN_METHOD_ROOT = List.of(
            "c.CaptureClosureCells",
            "c.MaterializeCurrentClosure",
            "c.CallNilaryMethod");

    /*
     * The decoding Utf8 member is a counting copy of the library decoder; the
     * cursor methods are the library cursor's peek and three reduced shapes.
     */
    private static final String CURSOR = """
            log: {
                decodes: 0
            }

            Utf8: {
                scalarAt: (bytes, offset) => {
                    log.decodes = log.decodes + 1
                    probe()
                    lead: bytes[offset]
                    result: lead
                    if(lead >= 240) {
                        result = ((lead - 240) * 262144) + ((bytes[offset + 1] - 128) * 4096) +
                            ((bytes[offset + 2] - 128) * 64) + (bytes[offset + 3] - 128)
                    } else {
                        if(lead >= 224) {
                            result = ((lead - 224) * 4096) + ((bytes[offset + 1] - 128) * 64) +
                                (bytes[offset + 2] - 128)
                        } else {
                            if(lead >= 192) {
                                result = ((lead - 192) * 64) + (bytes[offset + 1] - 128)
                            }
                        }
                    }
                    result
                }
            }

            create: (source) => {
                sourceBytes: Encoding.UTF8.encode(source)
                byteLimit: sourceBytes.size()
                bytePosition: 0

                cursor: {
                    advance: (count) => {
                        bytePosition = bytePosition + count
                    }
                    // Current scalar, or -1 at the end of the source.
                    peek: () => {
                        result: -1
                        if(bytePosition < byteLimit) {
                            lead: sourceBytes[bytePosition]
                            result = lead
                            if(lead >= 128) {
                                result = Utf8.scalarAt(sourceBytes, bytePosition)
                            }
                        }
                        result
                    }
                    peekIndexed: () => {
                        result: -1
                        if(bytePosition < byteLimit) {
                            lead: sourceBytes[bytePosition]
                            result = lead
                        }
                        result
                    }
                    peekNested: () => {
                        result: -1
                        if(bytePosition < byteLimit) {
                            lead: 200
                            result = lead
                            if(lead >= 128) {
                                result = Utf8.scalarAt(sourceBytes, bytePosition)
                            }
                        }
                        result
                    }
                    peekFlat: () => {
                        result: -1
                        if(bytePosition < byteLimit) {
                            lead: 200
                            result = lead
                        }
                        result
                    }
                }
                cursor
            }
            """;

    private static final Predicate<String> PEEK = text -> text.contains(METHOD_START)
            && text.contains("lead: sourceBytes[bytePosition]")
            && text.contains("Utf8.scalarAt");
    private static final Predicate<String> PEEK_INDEXED = text -> text.contains(METHOD_START)
            && text.contains("lead: sourceBytes[bytePosition]")
            && !text.contains("Utf8.scalarAt");
    private static final Predicate<String> PEEK_NESTED = text -> text.contains(METHOD_START)
            && text.contains("lead: 200")
            && text.contains("Utf8.scalarAt");
    private static final Predicate<String> PEEK_FLAT = text -> text.contains(METHOD_START)
            && text.contains("lead: 200")
            && !text.contains("Utf8.scalarAt");

    @Test
    void asciiNonAsciiAndEndResultsOfEveryShape() throws Exception {
        execute(CURSOR + """
                c: create("Aé")
                ok: (c.peek() == 65) && (c.peekIndexed() == 65) && (c.peekFlat() == 200)
                ok = ok && (log.decodes == 0)
                ok = ok && (c.peekNested() == 65) && (log.decodes == 1)
                c.advance(1)
                ok = ok && (c.peek() == 233) && (log.decodes == 2)
                ok = ok && (c.peekIndexed() == 195) && (c.peekFlat() == 200) && (log.decodes == 2)
                ok = ok && (c.peekNested() == 233) && (log.decodes == 3)
                c.advance(2)
                ok = ok && (c.peek() == -1) && (c.peekIndexed() == -1)
                ok = ok && (c.peekNested() == -1) && (c.peekFlat() == -1)
                ok = ok && (log.decodes == 3)
                empty: create("")
                ok && (empty.peek() == -1) && (empty.peekNested() == -1) && (log.decodes == 3)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    @Test
    void everyScalarWidthAndRepeatedEntry() throws Exception {
        execute(CURSOR + """
                c: create("aé€😀")
                ok: true
                i: 0
                while(i < 30) {
                    ok = ok && (c.peek() == 97)
                    i = i + 1
                }
                c.advance(1)
                i = 0
                while(i < 30) {
                    ok = ok && (c.peek() == 233)
                    i = i + 1
                }
                c.advance(2)
                ok = ok && (c.peek() == 8364)
                c.advance(3)
                ok = ok && (c.peek() == 128512)
                c.advance(4)
                ok && (c.peek() == -1) && (log.decodes == 32)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    /*
     * Both comparisons, the indexed read and both controls of peek belong to
     * its method root; no callback of the four shapes has a physical root,
     * and no Closure materialization is introduced for them. Inline callbacks
     * capture nothing, so neither the method nor the callbacks create a scope
     * frame in these shapes.
     */
    @Test
    void controlsAndIndexedReadsBelongToTheMethodRoot() throws Exception {
        execute(CURSOR + """
                c: create("éA")
                (c.peek() == 233) && (c.peekIndexed() == 195) &&
                        (c.peekNested() == 233) && (c.peekFlat() == 200)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);

            List<String> peek = names(run.methodRoot(PEEK));
            assertTrue(count(peek, "c.BinarySubscript") >= 1, peek.toString());
            assertTrue(count(peek, "c.RichCompareLt") >= 1, peek.toString());
            assertTrue(count(peek, "c.RichCompareGe") >= 1, peek.toString());
            assertEquals(1L, count(peek, "c.NumberNegative"), peek.toString());
            for (Predicate<String> shape : List.of(PEEK, PEEK_INDEXED, PEEK_NESTED, PEEK_FLAT)) {
                List<String> instructions = names(run.methodRoot(shape));
                // I218 (A2): bindings reached only by inline callbacks stay
                // LOCALs, so the method root owns no scope frame.
                assertEquals(0L, count(instructions, "c.CreateScopeFrame"),
                        "inline callbacks create no captured bindings: " + instructions);
                for (String absent : ABSENT_IN_METHOD_ROOT) {
                    assertEquals(0L, count(instructions, absent),
                            absent + " in " + instructions);
                }
            }
            assertTrue(count(names(run.methodRoot(PEEK_INDEXED)), "c.BinarySubscript") >= 1);
            assertTrue(count(names(run.methodRoot(PEEK_NESTED)), "c.RichCompareGe") >= 1);

            // No physical root holds only a callback of a cursor method.
            assertEquals(0, run.rootsMatching(text -> text.contains("result = lead")
                    && !text.contains(METHOD_START)).size());
            assertEquals(0, run.rootsMatching(
                    text -> text.contains("result = Utf8.scalarAt(sourceBytes, bytePosition)")
                            && !text.contains(METHOD_START)).size());
        });
    }

    /* The explicit decoding call is entered directly from the method root. */
    @Test
    void nonAsciiDecodingIsCalledFromTheMethodRoot() throws Exception {
        execute(CURSOR + """
                c: create("é")
                (c.peek() == 233) && (c.peekNested() == 233) && (log.decodes == 2)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
            assertEquals(2, run.probe.stacks.size());
            assertCalledFrom(run, run.probe.stacks.get(0), PEEK);
            assertCalledFrom(run, run.probe.stacks.get(1), PEEK_NESTED);
        });
    }

    /* Each admitted inline callback keeps its own RootTag for tools. */
    @Test
    void inlineCallbacksKeepTheirRootTags() throws Exception {
        execute(CURSOR + """
                create("A").peek()
                """, run -> {
            assertEquals(65L, run.result);
            ProtosBytecodeRootNode peek = run.methodRoot(PEEK);
            assertEquals(3, rootTags(peek.getBytecodeNode().getTagTree()),
                    "the method RootTag plus one RootTag per inline callback");
        });
    }

    @Test
    void multipleNestedLevelsRunInline() throws Exception {
        execute("""
                deep: (n) => {
                    r: 0
                    if(n > 0) {
                        a: n * 2
                        if(a > 2) {
                            if(a > 4) {
                                r = a + 100
                            } else {
                                r = a
                            }
                        }
                    }
                    r
                }
                (deep(0) == 0) && (deep(1) == 0) && (deep(2) == 4) && (deep(3) == 106)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
            assertEquals(0, run.rootsMatching(text -> text.contains("r = a + 100")
                    && !text.contains("r: 0")).size());
        });
    }

    @Test
    void shadowingPresenceAndRepeatedLoopEntry() throws Exception {
        execute("""
                shadow: (x) => {
                    lead: 1
                    r: 0
                    if(x > 0) {
                        lead: x * 10
                        if(lead > 15) {
                            r = lead
                        }
                    }
                    r + lead
                }
                loopSum: (n) => {
                    total: 0
                    i: 0
                    while(i < n) {
                        if(i >= 0) {
                            v: i * 2
                            if(v > 4) {
                                total = total + v
                            }
                        }
                        i = i + 1
                    }
                    total
                }
                ok: (shadow(0) == 1) && (shadow(1) == 1) && (shadow(2) == 21)
                ok && (loopSum(5) == 14) && (loopSum(0) == 0) && (loopSum(5) == 14)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    /* An escaping Closure retains its cell inside an inline control region. */
    @Test
    void escapingClosureKeepsItsCellWithoutPhysicalControlCallback() throws Exception {
        execute("""
                escape: (x) => {
                    f: () => { 0 }
                    if(x > 0) {
                        lead: x
                        if(lead > 1) {
                            f = () => { lead }
                        }
                    }
                    f()
                }
                (escape(2) == 2) && (escape(1) == 0) && (escape(0) == 0) && (escape(5) == 5)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
            ProtosBytecodeRootNode owner = run.methodRoot(
                    text -> text.contains("f: () => { 0 }")
                            && text.contains("lead: x"));

            assertEquals(0, run.rootsMatching(text -> text.contains("lead: x")
                    && !text.contains("f: () => { 0 }")).size());

            List<String> instructions = names(owner);
            assertTrue(count(instructions, "c.CreateScopeFrame") >= 1);
            assertTrue(count(instructions, "c.MaterializeCurrentClosure")
                            + count(instructions, "c.MaterializeClosure") >= 1,
                    "the escaping Closure captures the invocation's scope: " + instructions);

            assertTrue(run.rootsMatching(text -> text.contains("lead")
                            && !text.contains("lead: x")
                            && !text.contains("f ="))
                    .stream()
                    .anyMatch(root -> count(names(root), "c.LoadScoped") >= 1));
        });

        System.out.println("PERF080_CAPTURED_CONTROL_INLINE=YES");
        System.out.println("PERF080_ESCAPING_CLOSURE_CELL_RETAINED=YES");
    }

    @Test
    void capturedCellSharingAndRootBindingWrites() throws Exception {
        execute("""
                share: (x) => {
                    r: 0
                    bump: () => { r = r + 1 }
                    if(x > 0) {
                        lead: x
                        if(lead > 1) {
                            r = r + lead
                            bump()
                        }
                    }
                    r
                }
                (share(3) == 4) && (share(1) == 0) && (share(0) == 0)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    @Test
    void contextObservationAndMutation() throws Exception {
        execute("""
                observe: (x) => {
                    r: 0
                    seen: false
                    if(x > 0) {
                        lead: x
                        seen = context.hasSlot("lead")
                        context.lead = lead + 1
                        if(lead > 1) {
                            r = lead
                        }
                    }
                    seen && (r == x + 1)
                }
                observe(1) && observe(4)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    /* A custom at is the selected behavior, called once from the method root. */
    @Test
    void customIndexedBehaviorRunsFromTheMethodRoot() throws Exception {
        execute("""
                reads: { count: 0 }
                custom: {
                    at: (i) => {
                        reads.count = reads.count + 1
                        probe()
                        300 + i
                    }
                }
                peekCustom: (s, position) => {
                    result: -1
                    if(position < 10) {
                        lead: s[position]
                        result = lead
                        if(lead >= 128) {
                            result = lead + 1
                        }
                    }
                    result
                }
                (peekCustom(custom, 2) == 303) && (reads.count == 1) &&
                        (peekCustom(custom, 20) == -1) && (reads.count == 1)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
            assertEquals(1, run.probe.stacks.size());
            List<RootNode> stack = run.probe.stacks.get(0);
            assertTrue(stack.size() >= 3, stack.toString());
            String caller = sectionText(stack.get(2));
            assertTrue(caller.contains(METHOD_START) && caller.contains("lead: s[position]"),
                    caller);
        });
    }

    @Test
    void indexIsEvaluatedExactlyOnce() throws Exception {
        execute("""
                count: 0
                index: () => {
                    count = count + 1
                    0
                }
                once: (s) => {
                    r: -1
                    if(count < 100) {
                        lead: s[index()]
                        r = lead
                        if(lead >= 128) {
                            r = lead + 1
                        }
                    }
                    r
                }
                ok: (once(Encoding.UTF8.encode("A")) == 65) && (count == 1)
                ok && (once(Encoding.UTF8.encode("é")) == 196) && (count == 2)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    @Test
    void errorsAndNonLocalReturnLeaveTheMethod() throws Exception {
        execute("""
                failing: (s) => {
                    r: 0
                    if(r < 1) {
                        lead: s[5]
                        if(lead >= 0) {
                            r = lead
                        }
                    }
                    r
                }
                early: (x) => {
                    if(x > 0) {
                        lead: x * 1
                        if(lead > 1) {
                            return lead * 10
                        }
                    }
                    0
                }
                caught: false
                Error.handle(() => { failing(Encoding.UTF8.encode("A")) }, (error) => {
                    caught = true
                    error
                })
                caught && (early(2) == 20) && (early(1) == 0) && (early(0) == 0)
                """, run -> {
            assertEquals(Boolean.TRUE, run.result);
        });
    }

    /* A suspension inside an admitted body resumes without repeating any effect. */
    @Test
    void suspensionInsideAnAdmittedBodyResumesOnce() throws Exception {
        ProtosI115NumericOverloadContinuationTest.Harness h =
                new ProtosI115NumericOverloadContinuationTest.Harness();
        ProtosFutureValue result = h.task("""
                log: {
                    calls: 0
                    after: 0
                    bump: () => {
                        this.after = this.after + 1
                    }
                }
                box: {
                    at: (i) => {
                        log.calls = log.calls + 1
                        gate.value() + i
                    }
                }
                suspended: (b) => {
                    r: 0
                    if(r < 1) {
                        lead: b[0]
                        log.bump()
                        if(lead >= 5) {
                            r = lead * 2
                        }
                    }
                    r
                }
                (() => suspended(box)).future()
                """);
        h.idle();
        assertEquals(ProtosFutureValue.State.PENDING, result.state());
        h.assertLog(1, 0);
        h.open(h.gate, 5L);
        ProtosI115NumericOverloadContinuationTest.assertResolved(result, "10");
        h.assertLog(1, 1);
    }

    private static void assertCalledFrom(Run run, List<RootNode> stack, Predicate<String> shape) {
        assertTrue(stack.size() >= 3, stack.toString());
        assertSame(run.methodRoot(shape), stack.get(2),
                () -> "decoding was not called from the method root: " + stack);
    }

    private record Run(Object result, Probe probe, List<ProtosBytecodeRootNode> roots) {
        /* The smallest physical root whose source satisfies {@code shape}: the method itself. */
        ProtosBytecodeRootNode methodRoot(Predicate<String> shape) {
            return roots.stream()
                    .filter(root -> shape.test(sectionText(root)))
                    .min(Comparator.comparingInt(root -> sectionText(root).length()))
                    .orElseThrow(() -> new AssertionError("no root for the shape"));
        }

        List<ProtosBytecodeRootNode> rootsMatching(Predicate<String> predicate) {
            return roots.stream().filter(root -> predicate.test(sectionText(root))).toList();
        }
    }

    @FunctionalInterface
    private interface Check {
        void accept(Run run) throws Exception;
    }

    /* Runs {@code program} as a module and checks it while its Context is entered. */
    private static void execute(String program, Check check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                Probe probe = new Probe();
                ProtosActivation module = probe.module();
                ProtosBytecodeRootNode root = lowerRoot(program);
                Object result = root.getCallTarget().call(module);
                root.getRootNodes().ensureComplete();
                List<ProtosBytecodeRootNode> roots = root.getRootNodes().getNodes().stream()
                        .map(ProtosBytecodeRootNode.class::cast).toList();
                check.accept(new Run(result, probe, roots));
            } finally {
                context.leave();
            }
        }
    }

    private static String sectionText(RootNode root) {
        SourceSection section = root instanceof ProtosBytecodeRootNode bytecode
                ? bytecode.getBytecodeNode().getSourceSection()
                : root.getSourceSection();
        return section == null || !section.isAvailable() ? "" : section.getCharacters().toString();
    }

    private static long count(List<String> instructions, String prefix) {
        return instructions.stream().filter(name -> name.startsWith(prefix)).count();
    }

    private static List<String> names(ProtosBytecodeRootNode root) {
        return root.getBytecodeNode().getInstructionsAsList().stream()
                .map(ProtosInstructionNames::of).toList();
    }

    private static int rootTags(TagTree tree) {
        int count = tree.hasTag(StandardTags.RootTag.class) ? 1 : 0;
        for (TagTree child : tree.getTreeChildren()) {
            count += rootTags(child);
        }
        return count;
    }

    /* A native probe binding recording the guest CallTarget stack of every call. */
    private static final class Probe {
        final List<List<RootNode>> stacks = new ArrayList<>();

        ProtosActivation module() throws Exception {
            ProtosActivation module =
                    new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
            module.context().createLocalSlot(
                    "probe",
                    ProtosClosureValue.externalClosure(
                            (activation, supplied) -> {
                                List<RootNode> stack = new ArrayList<>();
                                Truffle.getRuntime().iterateFrames(frame -> {
                                    stack.add(((RootCallTarget) frame.getCallTarget())
                                            .getRootNode());
                                    return null;
                                });
                                stacks.add(stack);
                                return ProtosNullValue.INSTANCE;
                            }));
            return module;
        }
    }

    private static ProtosBytecodeRootNode lowerRoot(String characters) {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, characters, "perf053-captured-control.protos")
                        .build();
        CanonicalSequence sequence =
                (CanonicalSequence)
                        new Canonicalizer()
                                .canonicalize(new ProtosParser(characters).parseProgram());
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source)
                .lowerRoot(sequence);
    }
}
