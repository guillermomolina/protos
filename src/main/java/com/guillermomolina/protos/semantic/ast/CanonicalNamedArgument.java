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
import java.util.Objects;

/**
 * D237: one named call argument in source order.
 *
 * <p>This is a call-argument descriptor, not an independently
 * executable expression. The name is a literal formal-parameter
 * label; evaluating the enclosed expression does not create a slot
 * with that name.
 */
public record CanonicalNamedArgument(
        String name,
        CanonicalExpression expression,
        SourceSpan span)
        implements CanonicalExpression {

    public CanonicalNamedArgument {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(span, "span");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("empty argument label");
        }
    }

    @Override
    public boolean equalsSemantic(CanonicalExpression other) {
        return other instanceof CanonicalNamedArgument that
                && name.equals(that.name)
                && expression.equalsSemantic(that.expression);
    }
}
