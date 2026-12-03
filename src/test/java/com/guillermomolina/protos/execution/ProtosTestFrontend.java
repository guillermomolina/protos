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

import com.guillermomolina.protos.analysis.ProtosStaticAnalysisCore;
import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.ToolingProjection;
import com.guillermomolina.protos.lexer.Token;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Production Protos recognition for tests that need written Surface trees, tokens or tooling
 * facts as input to another component (canonicalization, binding, lowering, analysis).
 *
 * <p>Inside an entered ordinary Protos Context the source is recognized by that Context's own
 * frontend; otherwise by the frontend of one shared host execution Context of the test JVM, so
 * the private compiler is initialized once rather than per test. Nothing here recognizes source
 * in Java. The shared Context lives no longer than the JUnit run: {@link
 * ProtosTestFrontendCustody} closes it when the run ends. Test-only; never a production cache.
 */
public final class ProtosTestFrontend {
    private static ProtosPolyglotExecutionContext shared;
    private static ProtosStaticAnalysisCore sharedAnalysis;

    private ProtosTestFrontend() {}

    private static synchronized ProtosPolyglotExecutionContext shared() {
        if (shared == null) {
            shared = ProtosPolyglotExecutionContext.open(
                    InputStream.nullInputStream(),
                    OutputStream.nullOutputStream(),
                    OutputStream.nullOutputStream());
        }
        return shared;
    }

    /** Closes the shared frontend Context at the end of the test run. */
    static synchronized void closeShared() {
        ProtosPolyglotExecutionContext existing = shared;
        shared = null;
        sharedAnalysis = null;
        if (existing != null) {
            existing.close();
        }
    }

    /** One analysis over the shared frontend Context; closing it leaves the Context open. */
    public static synchronized ProtosStaticAnalysisCore analysis() {
        if (sharedAnalysis == null) {
            sharedAnalysis = new ProtosStaticAnalysisCore(shared());
        }
        return sharedAnalysis;
    }

    private static ProtosCompilerFrontend enteredFrontendOrNull() {
        ProtosLanguageContext entered = ProtosLanguageContext.currentIfEnteredForRuntime();
        return entered == null || entered.isCompilerContextForRuntime()
                ? null
                : entered.compilerFrontendForRuntime();
    }

    /** The strictly recognized written tree of {@code source}. */
    public static SurfaceSequence parse(String source) {
        ProtosCompilerFrontend entered = enteredFrontendOrNull();
        return entered != null ? entered.recognizeText(source) : shared().recognizeProgram(source);
    }

    /** The strict lexical partition of {@code source}. */
    public static LexicalProjection lex(String source) {
        ProtosCompilerFrontend entered = enteredFrontendOrNull();
        return entered != null ? entered.recognizeLexical(source) : shared().recognizeLexical(source);
    }

    /** The grammar token occurrences of {@code source}, EOF included. */
    public static List<TokenOccurrence> tokenOccurrences(String source) {
        return lex(source).tokens();
    }

    /** The grammar tokens of {@code source}, EOF included. */
    public static List<Token> tokens(String source) {
        return tokenOccurrences(source).stream().map(TokenOccurrence::token).toList();
    }

    /** The strict tooling projection of {@code source}. */
    public static ToolingProjection tooling(String source) {
        ProtosCompilerFrontend entered = enteredFrontendOrNull();
        return entered != null ? entered.recognizeTooling(source) : shared().recognizeTooling(source);
    }
}
