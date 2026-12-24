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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.guillermomolina.protos.semantic.ast;

import com.guillermomolina.protos.source.SourceSpan;
import java.util.List;
import java.util.Objects;

public record CanonicalSend(
        CanonicalExpression receiver,
        String message,
        List<CanonicalExpression> arguments,
        SourceSpan span,
        boolean contextual)
        implements CanonicalExpression {

    public CanonicalSend(
            CanonicalExpression receiver,
            String message,
            List<CanonicalExpression> arguments,
            SourceSpan span) {
        this(receiver, message, arguments, span, false);
    }

    public CanonicalSend {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(message, "message");
        arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        Objects.requireNonNull(span, "span");
    }

    @Override
    public boolean equalsSemantic(CanonicalExpression other) {
        return other instanceof CanonicalSend that
                && receiver.equalsSemantic(that.receiver)
                && message.equals(that.message)
                && CanonicalSemantics.equalLists(arguments, that.arguments, CanonicalExpression::equalsSemantic)
                && contextual == that.contextual;
    }
}
