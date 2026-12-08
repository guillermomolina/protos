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

import static org.junit.jupiter.api.Assertions.*;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosActorModuleState;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Actual Standard Library imports, independent initialization and Actor-local error identity. */
final class ProtosSourceAnalysisModuleTest {
    private static final List<String> MODULES = List.of("lexer", "highlight", "parser");

    private static ProtosPrelude bootstrap() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(Path.of("protos/lib/core"),
                new ProtosStandardLibraryModuleResolver(Path.of("protos/lib")));
    }

    private static ProtosModuleKey key(String name) {
        return ProtosStandardLibraryModuleResolver.moduleKey("source/" + name);
    }

    private static ProtosObjectValue load(ProtosActivation actor, String name) {
        ProtosObjectValue module = assertInstanceOf(ProtosObjectValue.class,
                ProtosTestExecutionSupport.evaluate("import(\"std:source/" + name + "\")", actor));
        if (name.equals("lexer") || name.equals("parser")) {
            String operation = name.equals("lexer") ? "lex" : "parse";
            ProtosClosureValue closure = assertInstanceOf(ProtosClosureValue.class,
                    module.readLocalSlot(operation).orElseThrow());
            ProtosClosureExecutionPlan plan = closure.preparedExecutionPlanOrNullForRuntime();
            assertNotNull(plan.preparedMemberOrNull());
            assertNull(plan.definitionForRuntime());
        }
        return module;
    }

    private static void absent(ProtosActivation actor) {
        for (String name : MODULES) assertTrue(actor.actorModuleState().lookup(key(name)).isEmpty(), name);
    }

    @Test
    void bootstrapAndEachPublicImportHaveIndependentInitialization() throws Exception {
        for (String selected : MODULES) {
            ProtosPrelude prelude = bootstrap();
            ProtosActivation actor = prelude.newModuleActivation();
            absent(actor);
            ProtosObjectValue imported = load(actor, selected);
            for (String name : MODULES) {
                var record = actor.actorModuleState().lookup(key(name));
                boolean expected = name.equals(selected) || name.equals("lexer");
                assertEquals(expected, record.isPresent(), selected + " -> " + name);
                if (expected) assertEquals(ProtosActorModuleState.InitializationState.READY,
                        record.orElseThrow().state());
            }
            assertSame(imported, load(actor, selected));
            assertSame(imported, actor.actorModuleState().lookup(key(selected)).orElseThrow().instance());
        }
    }

    @Test
    void moduleInstancesAndErrorPrototypesAreActorLocalAndFailuresUseTheImportingLexer()
            throws Exception {
        ProtosPrelude prelude = bootstrap();
        ProtosActivation left = prelude.newModuleActivation();
        ProtosActivation right = prelude.newModuleActivation();
        absent(left);
        absent(right);
        for (String name : MODULES) {
            ProtosObjectValue first = load(left, name);
            assertTrue(right.actorModuleState().lookup(key(name)).isEmpty());
            ProtosObjectValue second = load(right, name);
            assertNotSame(first, second, name);
            assertSame(first, load(left, name));
            for (String error : List.of("LexicalError", "LexerLimitError", "ParseError", "ParserLimitError")) {
                if (first.hasLocalSlot(error)) {
                    assertSame(prelude.bindings().readLocalSlot("Error").orElseThrow(),
                            assertInstanceOf(ProtosObjectValue.class,
                                    first.readLocalSlot(error).orElseThrow()).parent().orElseThrow());
                    assertNotSame(first.readLocalSlot(error).orElseThrow(),
                            second.readLocalSlot(error).orElseThrow(), error);
                }
            }
        }
        for (ProtosActivation actor : List.of(left, right)) {
            assertEquals(true, ProtosTestExecutionSupport.evaluate("""
                    Lexer: import("std:source/lexer")
                    Parser: import("std:source/parser")
                    Highlight: import("std:source/highlight")
                    lexical: Lexer.LexicalError.handle(() => { Parser.parse("@"); false },
                        (error) => { true })
                    limited: Lexer.LexerLimitError.handle(() => {
                        Highlight.runs("x", maxPieces: 1); false
                    }, (error) => { true })
                    parserLimited: Lexer.LexerLimitError.handle(() => {
                        Parser.parse("x", maxPieces: 1); false
                    }, (error) => { true })
                    originalLex: Lexer.slotValue("lex")
                    occurrence: Lexer.LexerLimitError { limit: "maxPieces"; maximum: 1 }
                    Lexer.lex = (source, recover: false, maxScalars: 262144, maxPieces: 262145) => {
                        occurrence.signal()
                    }
                    fromParser: Lexer.LexerLimitError.handle(() => { Parser.parse("x") },
                        (error) => { error })
                    fromHighlight: Lexer.LexerLimitError.handle(() => { Highlight.runs("x") },
                        (error) => { error })
                    Lexer.lex = originalLex
                    lexical && limited && parserLimited &&
                        (fromParser === occurrence) && (fromHighlight === occurrence)
                    """, actor));
        }
    }
}
