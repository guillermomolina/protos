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
package com.guillermomolina.protos.runtime.io;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import java.io.IOException;
import java.util.Objects;

/**
 * The host-provisioned {@code hostPaths} capability of one Process ({@code FILESYSTEM.md} §20.6).
 *
 * <p>Like {@link ProtosFilesystemValue}, it is a marker that isolation and transfer machinery can
 * reject, and the private Core bridge can authenticate. Its locator is never a Protos slot.
 */
public final class ProtosHostPathsValue extends ProtosObjectValue {
    /** Resolves nonempty host path text inside the owning Actor. */
    @FunctionalInterface
    public interface Locator {
        /**
         * @throws IllegalArgumentException when the text is not an accepted host path
         * @throws IOException when the location cannot be resolved or the authority was revoked
         */
        Object locate(ProtosActivation activation, String text, boolean followLink)
                throws IOException;
    }

    private Locator locator;

    public ProtosHostPathsValue() {
        super(ProtosObjectValue.rootObject());
    }

    /** One-time binding, before guest code can reach this capability. */
    public synchronized void bindLocatorForRuntime(Locator bound) {
        Objects.requireNonNull(bound, "bound");
        if (locator != null) {
            throw new IllegalStateException("host path locator is already bound");
        }
        locator = bound;
    }

    /** The bound locator; {@code null} when none was installed. */
    public synchronized Locator locatorForRuntime() {
        return locator;
    }
}
