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
import java.util.Optional;

public record CanonicalObject(
        Optional<CanonicalExpression> parent,
        CanonicalSequence body,
        SourceSpan span)
        implements CanonicalExpression {
    public CanonicalObject {
        Objects.requireNonNull(parent, "parent");
        parent = parent.map(Objects::requireNonNull);
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(span, "span");
    }

    public java.util.Set<String> reservedLocalSlotNames() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (CanonicalExpression expression : body.expressions()) {
            if (expression instanceof CanonicalCreate create && create.target().isEmpty()) {
                names.add(create.name());
            } else if (expression instanceof CanonicalMultipleCreate create) {
                names.addAll(create.names());
            }
        }
        return java.util.Collections.unmodifiableSet(names);
    }

    @Override
    public boolean equalsSemantic(CanonicalExpression other) {
        return other instanceof CanonicalObject that
                && CanonicalSemantics.equalOptionals(parent, that.parent)
                && body.equalsSemantic(that.body);
    }
}
