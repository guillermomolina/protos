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

import com.guillermomolina.protos.cli.ProtosCli;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/** Test-only in-process host around the existing synchronous CLI execution boundary. */
public final class TerminalScreenHost {
    private TerminalScreenHost() {}

    public static void main(String[] args) {
        Signal winch = new Signal("WINCH");
        AtomicInteger delivered = new AtomicInteger();
        SignalHandler host = signal -> delivered.incrementAndGet();
        SignalHandler previous = Signal.handle(winch, host);
        try {
            // Install before any Context or Screen acquisition. Unlike a
            // bootstrap handler, this callable remains in the guest's process.
            int status = new ProtosCli().run(args, System.in, System.out, System.err);
            if (status != 0) {
                throw new AssertionError("Screen program exited " + status);
            }
            if (Signal.handle(winch, host) != host) {
                throw new AssertionError("Screen replaced the host SIGWINCH handler");
            }
            int during = delivered.get();
            if (during == 0) {
                throw new AssertionError("host handler received no resize signal during Screen use");
            }
            Signal.raise(winch);
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (delivered.get() == during && System.nanoTime() < deadline) {
                LockSupport.parkNanos(1_000_000L);
            }
            if (delivered.get() == during) {
                throw new AssertionError("host handler did not run after Screen close");
            }
            System.err.println("TERMINAL-HOST-HANDLER-PASS");
        } finally {
            Signal.handle(winch, previous);
        }
    }
}
