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

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.Objects;

public final class ProtosSourceCompiler {
    private final Canonicalizer canonicalizer;

    public ProtosSourceCompiler() {
        this.canonicalizer = new Canonicalizer();
    }

    /**
     * The single compile-from-Surface tail: canonicalization, binding analysis and Bytecode DSL
     * lowering of an already recognized written tree of {@code source}.
     *
     * <p>Trees recognized by the Protos compiler frontend, and at build time the trees of the
     * prepared bootstrap sources, reach this same tail; neither is a second canonicalizer or
     * lowering. The source is compiled through the single proof-optimized Bytecode DSL lowering.
     */
    @TruffleBoundary
    RootCallTarget compileSurface(Source source, ProtosLanguage language, SurfaceSequence surface) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(surface, "surface");
        CanonicalSequence canonical =
                (CanonicalSequence) canonicalizer.canonicalize(surface);
        // I106: the whole-tree lexical analysis is built once, before lowering.
        CanonicalBindingAnalysis bindingAnalysis =
                CanonicalBindingAnalyzer.analyzeModule(canonical);
        return new CanonicalToBytecodeLowerer(language, source, bindingAnalysis)
                .lowerRoot(canonical)
                .getCallTarget();
    }

    /**
     * Compiles {@code source} for the entered language Context {@code context}. A private
     * compiler Context first selects the admitted prepared code of a trusted bootstrap source,
     * rebuilt for that Context; otherwise the Context's Protos compiler frontend recognizes the
     * written tree, which reaches the single {@link #compileSurface} tail.
     */
    @TruffleBoundary
    RootCallTarget compileFor(ProtosLanguageContext context, Source source) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(source, "source");
        RootCallTarget prepared = context.preparedCodeForCompilation(source);
        if (prepared != null) {
            return prepared;
        }
        return compileSurface(
                source,
                context.languageForRuntime(),
                Objects.requireNonNull(context.recognizeForCompilation(source), "recognized Surface"));
    }
}
