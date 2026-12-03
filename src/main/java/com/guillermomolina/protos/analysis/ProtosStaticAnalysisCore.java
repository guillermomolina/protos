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

package com.guillermomolina.protos.analysis;

import com.guillermomolina.protos.execution.ProtosPolyglotExecutionContext;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.source.SourceSpan;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Editor-neutral static source-analysis entry point.
 *
 * <p>The surface deliberately owns no workspace state, LSP serialization, guest execution, or
 * module-resolution policy. Every source is recognized by the Protos compiler frontend of one
 * host execution Context, which this analysis owns or borrows from its caller; recognition
 * establishes no Process and no guest value escapes it. An owned Context is created once for
 * the analysis, reused by every operation, and closed deterministically by {@link #close()}.</p>
 */
public final class ProtosStaticAnalysisCore implements AutoCloseable {
    private final ProtosPolyglotExecutionContext frontend;
    private final boolean ownsFrontend;

    /** An independently owned analysis with its own frontend Context, closed by {@link #close()}. */
    public ProtosStaticAnalysisCore() {
        this(ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream()),
                true);
    }

    /** An analysis over the caller's frontend Context, which {@link #close()} leaves open. */
    public ProtosStaticAnalysisCore(ProtosPolyglotExecutionContext frontend) {
        this(frontend, false);
    }

    private ProtosStaticAnalysisCore(ProtosPolyglotExecutionContext frontend, boolean ownsFrontend) {
        this.frontend = Objects.requireNonNull(frontend, "frontend");
        this.ownsFrontend = ownsFrontend;
    }

    /** The host execution Context whose Protos frontend recognizes every analyzed source. */
    public ProtosPolyglotExecutionContext frontend() {
        return frontend;
    }

    public ProtosStaticParseResult parse(ProtosDocumentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");

        try {
            return new ProtosStaticParseResult.Parsed(
                    snapshot,
                    frontend.recognizeProgram(snapshot.characters()));
        } catch (ParseError error) {
            return new ProtosStaticParseResult.Failed(
                    snapshot,
                    error.getMessage(),
                    error.span(),
                    error.isUnexpectedEndOfSource());
        } catch (LexicalError error) {
            // An ordinary lexical error in edited source is a document failure,
            // not a server fault. The lexer reports one exact offset and no
            // extent, so the span is that empty point; an error without a
            // reported offset is not projected onto an invented position.
            OptionalInt offset = error.offset();
            if (offset.isEmpty() || offset.getAsInt() > snapshot.characters().length()) {
                throw error;
            }
            return new ProtosStaticParseResult.Failed(
                    snapshot,
                    error.getMessage(),
                    new SourceSpan(offset.getAsInt(), offset.getAsInt()),
                    false);
        }
    }

    /** The written tree of {@code source}, or {@code null} when it is lexically or syntactically invalid. */
    static SurfaceSequence parseOrNull(ProtosPolyglotExecutionContext frontend, String source) {
        try {
            return frontend.recognizeProgram(source);
        } catch (ParseError | LexicalError rejected) {
            return null;
        }
    }

    /**
     * Builds source-layout metadata only on explicit tooling demand.
     *
     * <p>The ordinary static parse path remains unchanged and retains no
     * trivia or parser source facts.</p>
     */
    public ProtosSourceLayoutView sourceLayout(
            ProtosDocumentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return ProtosSourceLayoutView.create(
                snapshot, frontend.recognizeTooling(snapshot.characters()));
    }

    /**
     * Resolves declaration navigation for one source offset in the supplied
     * immutable snapshot.
     *
     * <p>An exact generation-1 origin proof is returned when one exists.
     * Otherwise a bare-name read may resolve to its lexical declarations: the
     * source declarations its AST chain of lexical contexts can select,
     * including from deferred Closures and callbacks. Such a target is a
     * navigation candidate and does not claim that the slot is present when
     * the read runs; hover and references keep using the exact proof only.
     * Parse failure, a non-reference offset, or a read without either kind of
     * origin is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticDefinitionResult> definition(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");

        ProtosStaticParseResult parsed = parse(snapshot);
        if (!(parsed instanceof ProtosStaticParseResult.Parsed successful)) {
            return Optional.empty();
        }
        return ProtosStaticDefinitions.resolveDeclaration(successful, sourceOffset);
    }

    /**
     * Projects the LM010-A static hover for one source offset in the supplied
     * immutable snapshot.
     *
     * <p>Proven-binding facts reuse the D110 generation-1 definition proof;
     * syntax facts come only from the parsed surface AST. Parse failure or an
     * offset without verifiable information is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticHoverResult> hover(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");

        ProtosStaticParseResult parsed = parse(snapshot);
        if (!(parsed instanceof ProtosStaticParseResult.Parsed successful)) {
            return Optional.empty();
        }
        return ProtosStaticHover.resolve(successful, sourceOffset);
    }

    /**
     * Projects the LM010-B static completion for one cursor offset in the
     * supplied immutable snapshot.
     *
     * <p>{@code sourceOffset} may equal the snapshot length. Proven candidates
     * reuse the D110 generation-1 facts at the read site; reserved-word
     * candidates are accepted only by the real parser at that site. A position
     * that cannot be classified with certainty is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticCompletionResult> completion(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");
        return ProtosStaticCompletion.complete(frontend, snapshot, sourceOffset);
    }

    /**
     * Proves the D228-A1 REPL selector-completion site for one cursor offset in
     * the supplied immutable snapshot.
     *
     * <p>Syntactic only: the result identifies the replaceable selector span and
     * a receiver that is, through grouping alone, a lexical name or {@code this}.
     * No runtime state is consulted and no candidates are produced. A position
     * that is not unambiguously such a site is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticMemberCompletionSite> memberCompletionSite(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");
        return ProtosStaticMemberCompletion.find(frontend, snapshot, sourceOffset);
    }

    /**
     * Projects the LM010-C static signature help for one cursor offset in the
     * supplied immutable snapshot.
     *
     * <p>{@code sourceOffset} may equal the snapshot length. Only a call whose
     * receiver is, through grouping parentheses alone, a literal Closure has a
     * proven signature. An incomplete argument list is validated only through
     * a transient local repair that is never retained. A position that cannot
     * be classified with certainty is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticSignatureHelpResult> signatureHelp(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");
        return ProtosStaticSignatureHelp.resolve(frontend, snapshot, sourceOffset);
    }

    /**
     * Resolves the D124 generation-1 references relation for one exact seed
     * position in the supplied immutable snapshot.
     *
     * <p>The result is sound but deliberately not a global-completeness claim.
     * Parse failure, an ambiguous/unproven seed, or an unsupported source form
     * is an ordinary empty result.</p>
     */
    public Optional<ProtosStaticReferenceResult> references(
            ProtosDocumentSnapshot snapshot,
            int sourceOffset) {
        Objects.requireNonNull(snapshot, "snapshot");

        ProtosStaticParseResult parsed = parse(snapshot);
        if (!(parsed instanceof ProtosStaticParseResult.Parsed successful)) {
            return Optional.empty();
        }
        return ProtosStaticReferences.resolve(successful, sourceOffset);
    }

    /**
     * Runs the D194 initial correctness lint rules over the supplied immutable
     * snapshot.
     *
     * <p>Parse failure fails closed with no lint findings; parser diagnostics
     * remain the only report for an unparseable snapshot.</p>
     */
    public List<ProtosStaticLintDiagnostic> lint(ProtosDocumentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");

        ProtosStaticParseResult parsed = parse(snapshot);
        if (!(parsed instanceof ProtosStaticParseResult.Parsed successful)) {
            return List.of();
        }
        return ProtosStaticLint.check(successful);
    }

    /** Closes the owned frontend Context; a borrowed one is left to its owner. */
    @Override
    public void close() {
        if (ownsFrontend) {
            frontend.close();
        }
    }
}
