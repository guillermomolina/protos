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

import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.Option;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.debug.DebuggerTags;
import com.oracle.truffle.api.instrumentation.ProvidedTags;
import com.oracle.truffle.api.instrumentation.StandardTags;
import org.graalvm.options.OptionCategory;
import org.graalvm.options.OptionDescriptors;
import org.graalvm.options.OptionKey;
import org.graalvm.options.OptionStability;

/**
 * Truffle language identity and per-polyglot-context entry boundary for Protos.
 *
 * <p>PLAT054: a standard Polyglot {@code Context.eval} executes a {@link ProtosHostEvalRootNode}
 * that places the module body in the Context's lazily created Protos Process, and {@code
 * Context.getBindings} returns the Context's read-only {@link ProtosHostBindingsScope}.
 */
@ProvidedTags({
    StandardTags.StatementTag.class,
    StandardTags.ExpressionTag.class,
    StandardTags.CallTag.class,
    StandardTags.RootTag.class,
    // I115-H4-B EXPERIMENTAL: required by default Bytecode DSL root body tagging.
    StandardTags.RootBodyTag.class,
    DebuggerTags.AlwaysHalt.class
})
@TruffleLanguage.Registration(
        id = ProtosLanguage.ID,
        name = "Protos",
        defaultMimeType = ProtosLanguage.MIME_TYPE,
        characterMimeTypes = ProtosLanguage.MIME_TYPE)
@Option.Group(ProtosLanguage.ID)
public final class ProtosLanguage extends TruffleLanguage<ProtosLanguageContext> {
    public static final String ID = "protos";
    public static final String MIME_TYPE = "application/x-protos";

    @Option(
            name = "CoreRoot",
            help =
                    "Directory of the Protos Core library (protos/lib/core) used by a standard"
                            + " Polyglot embedding. When set it takes precedence over the language"
                            + " home and the Core packaged in the Protos JAR, and must name a Core"
                            + " directory.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<String> CORE_ROOT = new OptionKey<>("");

    /*
     * D205 (LIB022-B): the only authority of std:inspect. D208-A: it is independent of host
     * debugging (DAP) and selects no lowering.
     */
    @Option(
            name = "Inspect",
            help =
                    "Allow explicit, implementation-specific runtime inspection in this Context."
                            + " Independent of debugging and fixed for the life of the Context.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> INSPECT = new OptionKey<>(false);

    /**
     * D243-C: independent explicit embedding authorization.
     * Other Polyglot host permissions never imply Entropy authority.
     */
    @Option(
            name = "AllowEntropy",
            help =
                    "Explicitly grant secure host entropy to the initial RootActor"
                            + " of this Context. Independent of allowIO, allowHostAccess,"
                            + " sockets, filesystem, native access and inspection.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_ENTROPY = new OptionKey<>(false);

    /** Independent of allowAllAccess, I/O, foreign access, inspection and Entropy. */
    @Option(
            name = "AllowClock",
            help = "Explicitly grant wall-clock observation to this Context's initial RootActor module.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_CLOCK = new OptionKey<>(false);

    /**
     * Independent of allowAllAccess, I/O, host thread creation, foreign access, inspection,
     * Clock and Entropy: only this option provisions the monotonic Timing grant.
     */
    @Option(
            name = "AllowTiming",
            help = "Explicitly grant monotonic Timing to this Context's initial RootActor module.",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE)
    static final OptionKey<Boolean> ALLOW_TIMING = new OptionKey<>(false);

    /**
     * EXTERNAL_PROCESS.md §1: independent explicit embedding selection of external OS execution.
     * allowCreateProcess, allowAllAccess, allowIO and every other permission neither imply nor
     * replace it; the host's process-creation permission remains a separate precondition.
     */
    @Option(
            name = "AllowExecution",
            category = OptionCategory.USER,
            stability = OptionStability.STABLE,
            help = "Explicitly grant external OS execution to the initial RootActor of this Context.")
    static final OptionKey<Boolean> ALLOW_EXECUTION = new OptionKey<>(false);

    private final ProtosSourceCompiler sourceCompiler = new ProtosSourceCompiler();

    /*
     * Single-context assumption: Truffle invalidates compiled
     * single-context paths when another Context is initialized for this
     * language instance. Multi-context calls retain Context-local projection.
     */
    @CompilationFinal private boolean singleContext = true;

    @Idempotent
    boolean isSingleContextForRuntime() {
        return singleContext;
    }

    @Override
    protected void initializeMultipleContexts() {
        super.initializeMultipleContexts();
        singleContext = false;
    }

    @Override
    protected ProtosLanguageContext createContext(Env env) {
        return new ProtosLanguageContext(this, env);
    }

    @Override
    protected OptionDescriptors getOptionDescriptors() {
        return new ProtosLanguageOptionDescriptors();
    }

    /**
     * PLAT054 host binding scope. Querying it never creates the Process. A driver-owned Context
     * (CLI, Test Tool, hosted session, debug host) supports no standard host evaluation and keeps
     * having no language top scope, so debugger and tooling observation stay activation-local.
     */
    @Override
    protected Object getScope(ProtosLanguageContext context) {
        return context.hostExecutionContextOrNullForRuntime() == null
                ? context.hostBindingsScope()
                : null;
    }

    /**
     * Context close: terminates the embedded Process, if one was created, while the Context can
     * still be entered (PROCESS_IO.md §28 Process-Control Boundary), then closes the private
     * compiler Context of this Context's frontend, if one was created.
     */
    @Override
    protected void finalizeContext(ProtosLanguageContext context) {
        context.finalizeEmbeddedProcess();
        context.finalizeCompilerFrontend();
    }

    /**
     * Last close step, reached also when a cancelled or exiting close skips finalization: the
     * embedded Process admits nothing more and its carriers are stopped without waiting, and the
     * compiler frontend releases its references.
     */
    @Override
    protected void disposeContext(ProtosLanguageContext context) {
        context.disposeEmbeddedProcess();
        context.disposeCompilerFrontend();
    }

    String languageHomeForRuntime() {
        return getLanguageHome();
    }

    /**
     * Protos owns concurrency through its Actor/Task/P runtime rather than through carrier identity.
     * The language/context implementation state reached by Truffle is safe for concurrent external
     * carrier entry after the I026-A4B1 audit; semantic Actor/Task state remains explicit in
     * ProtosActivation and is not stored in a thread local.
     */
    @Override
    protected boolean isThreadAccessAllowed(Thread thread, boolean singleThreaded) {
        return true;
    }

    @Override
    protected CallTarget parse(ParsingRequest request) {
        if (!request.getArgumentNames().isEmpty()) {
            throw new IllegalArgumentException(
                    "Protos top-level parsing does not accept host argument names");
        }
        // PLAT067-B: every Context uses the one proof-optimized lowering. The entered Context's
        // own Protos compiler frontend recognizes the source.
        Source source = request.getSource();
        ProtosLanguageContext context = ProtosLanguageContext.current();
        boolean internal = context.hostExecutionContextOrNullForRuntime() != null
                || context.isCompilerContextForRuntime();
        try {
            return new ProtosHostEvalRootNode(
                            this,
                            sourceCompiler.compileFor(
                                    context, source))
                    .getCallTarget();
        } catch (ParseError error) {
            if (internal) {
                throw error;
            }
            throw new ProtosEmbeddingException(
                    error.getMessage(),
                    source.createSection(
                            error.span().startOffset(), error.span().length()),
                    error.isUnexpectedEndOfSource());
        } catch (LexicalError error) {
            if (internal) {
                throw error;
            }
            int offset = error.offset().orElse(-1);
            throw new ProtosEmbeddingException(
                    error.getMessage(),
                    offset >= 0
                            ? source.createSection(offset, 0)
                            : source.createUnavailableSection(),
                    false);
        }
    }
}
