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
import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.Truffle;

/**
 * I218 (PLAT087-C): the per-selector "not overridden" Assumptions of the
 * standard constructs whose inline regions are guarded by the kind of their
 * receiver (TruffleRuby {@code CoreMethodAssumptions}). One instance belongs
 * to each {@link ProtosLanguage}.
 *
 * <p>A standard loop runs its literal callbacks inline when its receiver is a
 * Closure without a nearer slot of the loop selector. While no Closure of
 * this language has ever had such a slot, the guard is the receiver kind
 * alone; the first such slot invalidates the selector's Assumption, which
 * deoptimizes every guarded site, and the sites then check the receiver's own
 * slot. A Boolean receiver has no slots and needs no Assumption.
 */
public final class ProtosCoreMethodAssumptions {
    private static final String[] LOOP_SELECTORS = {
        "whileTrue", "whileFalse", "untilTrue", "untilFalse"
    };

    private final Assumption[] closureLoopSelectorAbsent = new Assumption[LOOP_SELECTORS.length];

    ProtosCoreMethodAssumptions() {
        for (int index = 0; index < LOOP_SELECTORS.length; index++) {
            closureLoopSelectorAbsent[index] = Truffle.getRuntime().createAssumption(
                    "Protos: no Closure has its own " + LOOP_SELECTORS[index]);
        }
    }

    /** The Assumption that no Closure has its own slot {@code selector}. */
    Assumption closureLoopSelectorAbsent(String selector) {
        int index = indexOf(selector);
        if (index < 0) {
            throw new IllegalArgumentException("not a standard loop selector: " + selector);
        }
        return closureLoopSelectorAbsent[index];
    }

    private void closureSlotCreated(String name) {
        int index = indexOf(name);
        if (index >= 0) {
            closureLoopSelectorAbsent[index].invalidate();
        }
    }

    private static int indexOf(String name) {
        for (int index = 0; index < LOOP_SELECTORS.length; index++) {
            if (LOOP_SELECTORS[index].equals(name)) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Called after a slot {@code name} is created on {@code closure}: a loop
     * selector slot invalidates the Assumption of the current language.
     */
    @TruffleBoundary
    public static void onClosureSlotCreated(ProtosClosureValue closure, String name) {
        if (indexOf(name) < 0) {
            return;
        }
        ProtosLanguage language = ProtosLanguage.get(null);
        if (language != null) {
            language.coreMethodAssumptions().closureSlotCreated(name);
        }
    }
}
