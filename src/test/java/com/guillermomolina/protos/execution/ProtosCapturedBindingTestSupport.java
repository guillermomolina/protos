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

import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.frame.MaterializedFrame;
import java.util.List;

/**
 * Test access to the captured bindings of a source Closure: each one lives
 * in a slot of its owner's scope frame, reached from the Closure's
 * declaration scope. The owner scope frame and slot together are the
 * binding's identity, shared by every Closure that captures it.
 */
public final class ProtosCapturedBindingTestSupport {
    /** The layout of a scope frame holding one captured binding, in slot 1. */
    public static final FrameDescriptor ONE_BINDING_SCOPE = oneBindingScope();

    private static FrameDescriptor oneBindingScope() {
        FrameDescriptor.Builder builder = FrameDescriptor.newBuilder();
        builder.addSlots(2, FrameSlotKind.Object);
        return builder.build();
    }

    private ProtosCapturedBindingTestSupport() {
    }

    /** The binding in slot 1 of a scope frame a hand-built root produced. */
    public static CapturedBinding slotOneOf(Object scope) {
        if (!(scope instanceof MaterializedFrame frame)) {
            throw new AssertionError("expected a scope frame, got " + scope);
        }
        return new CapturedBinding(frame, 1);
    }

    /** One captured binding: the scope frame that owns it and its slot there. */
    public record CapturedBinding(MaterializedFrame scope, int slot) {
        public Object valueOrNull() {
            return scope.getObject(slot);
        }

        public void set(Object value) {
            scope.setObject(slot, value);
        }

        public void clear() {
            scope.setObject(slot, null);
        }

        /** Whether both handles denote the same physical binding. */
        public boolean sameBindingAs(CapturedBinding other) {
            return scope == other.scope && slot == other.slot;
        }
    }

    /** The captured bindings of {@code closure}, in the order its definition reaches them. */
    public static List<CapturedBinding> capturedBindings(ProtosClosureValue closure) {
        var template = closure.executionTemplateOrNullForRuntime();
        if (template == null) {
            return List.of();
        }
        MaterializedFrame declaration = closure.declarationFrameOrNullForRuntime();
        return template.capturedBindingsForTooling().stream()
                .map(binding -> new CapturedBinding(
                        scopeAt(declaration, binding.depth()), binding.slot()))
                .toList();
    }

    public static CapturedBinding capturedBinding(ProtosClosureValue closure, int index) {
        return capturedBindings(closure).get(index);
    }

    public static int capturedBindingCount(ProtosClosureValue closure) {
        return capturedBindings(closure).size();
    }

    private static MaterializedFrame scopeAt(MaterializedFrame declaration, int depth) {
        MaterializedFrame current = declaration;
        for (int level = 0; level < depth; level++) {
            if (current == null) {
                return null;
            }
            current = current.getObject(0) instanceof MaterializedFrame parent ? parent : null;
        }
        return current;
    }
}
