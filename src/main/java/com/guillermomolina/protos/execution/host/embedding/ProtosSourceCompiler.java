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

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.Objects;
import java.util.function.Function;

public final class ProtosSourceCompiler {
    private final Canonicalizer canonicalizer;

    public ProtosSourceCompiler() {
        this.canonicalizer = new Canonicalizer();
    }

    /**
     * Compiles {@code source} through the single proof-optimized Bytecode DSL lowering
     * (PLAT067-B). The result does not depend on whether the host enables a debugger: source,
     * tag and instrumentation information is materialized on demand by Truffle.
     */
    @TruffleBoundary
    RootCallTarget compileBytecode(Source source, ProtosLanguage language) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(language, "language");
        SurfaceSequence surface =
                new ProtosParser(source.getCharacters().toString()).parseProgram();
        return compileSurface(source, language, surface);
    }

    /**
     * The single compile-from-Surface tail: canonicalization, binding analysis and Bytecode DSL
     * lowering of an already recognized written tree of {@code source}.
     *
     * <p>I190-A: the production parser above and the experimental recognizers (generated seed
     * factories and the projected Protos parser tree) all reach this same tail; none of them is a
     * second canonicalizer or lowering. Upstream counterpart: GraalPy
     * {@code BuiltinFunctions.CompileNode.generic()}, whose AST branch converts the guest tree
     * ({@code AstModuleBuiltins.obj2sst()}) and then calls {@code language.compileModule()}
     * without parsing serialized source.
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
     * Compiles {@code source} for the entered language Context {@code context}. Without an
     * installed I190-A recognizer this is exactly {@link #compileBytecode}; with one, the
     * recognized tree reaches the same single {@link #compileSurface} tail.
     */
    @TruffleBoundary
    RootCallTarget compileFor(ProtosLanguageContext context, Source source) {
        Objects.requireNonNull(context, "context");
        Function<Source, SurfaceSequence> recognizer = context.sourceRecognizerOrNullForRuntime();
        if (recognizer == null) {
            return compileBytecode(source, context.languageForRuntime());
        }
        return compileSurface(
                source,
                context.languageForRuntime(),
                Objects.requireNonNull(recognizer.apply(source), "recognized Surface"));
    }
}
