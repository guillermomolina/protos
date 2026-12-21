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

import com.guillermomolina.protos.semantic.ast.CanonicalCall;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalExpression;
import com.guillermomolina.protos.semantic.ast.CanonicalMapConstruction;
import com.guillermomolina.protos.semantic.ast.CanonicalNamedArgument;
import com.guillermomolina.protos.semantic.ast.CanonicalSend;
import com.guillermomolina.protos.semantic.ast.CanonicalSpread;
import java.util.ArrayList;
import java.util.List;

/**
 * I218 (PLAT087-C, A2): the callback literals of the standard constructs,
 * which the lowering always runs as inline regions of the enclosing root
 * (TruffleSOM {@code mergeIntoScope}, TruffleRuby inlined operations). The
 * decision is purely syntactic, made once for the binding analysis and the
 * lowering alike: an inline region is not a capture boundary, so its
 * references to enclosing bindings never create cells. When the receiver
 * selects another behavior at run time, the literal becomes a genuine
 * Closure over the materialized declaration frame of the root.
 *
 * <ul>
 *   <li>control selectors ({@code ifTrue}, {@code ifFalse},
 *       {@code ifTrueIfFalse}, {@code whileTrue}, {@code whileFalse},
 *       {@code untilTrue}, {@code untilFalse}): every callback position;
 *   <li>{@code and}/{@code or}: the right operand;
 *   <li>{@code each}/{@code eachStep}: the iteration callback;
 *   <li>{@code caseOf} over a written case table: every literal action;
 *   <li>an immediately invoked parameterless literal with no arguments.
 * </ul>
 */
final class CanonicalInlineCallbackSites {
    private CanonicalInlineCallbackSites() {}

    /** The callback literals of {@code send} that run as inline regions. */
    static List<CanonicalClosure> inlineCallbacks(CanonicalSend send) {
        List<CanonicalExpression> arguments = send.arguments();
        if (hasVectorArgument(arguments)) {
            return List.of();
        }
        List<CanonicalClosure> callbacks = new ArrayList<>(2);
        String message = send.message();
        if (message == null) {
            return List.of();
        }
        switch (message) {
            case "ifTrue", "ifFalse" -> {
                if (arguments.size() == 1) {
                    addLiteral(callbacks, arguments.get(0));
                }
            }
            case "ifTrueIfFalse" -> {
                if (arguments.size() == 2) {
                    addLiteral(callbacks, arguments.get(0));
                    addLiteral(callbacks, arguments.get(1));
                }
            }
            case "whileTrue", "whileFalse", "untilTrue", "untilFalse" -> {
                if (arguments.size() == 1) {
                    addLiteral(callbacks, send.receiver());
                    addLiteral(callbacks, arguments.get(0));
                }
            }
            case "and", "or" -> {
                if (arguments.size() == 1) {
                    addLiteral(callbacks, arguments.get(0));
                }
            }
            case "each" -> {
                if (!send.contextual() && arguments.size() == 1) {
                    addLiteral(callbacks, arguments.get(0));
                }
            }
            case "eachStep" -> {
                if (!send.contextual() && arguments.size() == 2) {
                    addLiteral(callbacks, arguments.get(1));
                }
            }
            case "caseOf" -> {
                if (!send.contextual()
                        && arguments.size() == 1
                        && arguments.get(0) instanceof CanonicalMapConstruction table) {
                    for (CanonicalMapConstruction.Entry entry : table.entries()) {
                        addLiteral(callbacks, entry.value());
                    }
                }
            }
            default -> {}
        }
        return callbacks;
    }

    /** The immediately invoked literal of {@code call} that runs as an inline region, or null. */
    static CanonicalClosure inlineCallee(CanonicalCall call) {
        return call.receiver() instanceof CanonicalClosure closure
                        && call.arguments().isEmpty()
                        && closure.parameters().isEmpty()
                ? closure
                : null;
    }

    private static void addLiteral(List<CanonicalClosure> callbacks, CanonicalExpression operand) {
        if (operand instanceof CanonicalClosure closure) {
            callbacks.add(closure);
        }
    }

    private static boolean hasVectorArgument(List<CanonicalExpression> arguments) {
        for (CanonicalExpression argument : arguments) {
            if (argument instanceof CanonicalSpread || argument instanceof CanonicalNamedArgument) {
                return true;
            }
        }
        return false;
    }
}
