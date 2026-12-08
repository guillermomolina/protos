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

/* Linux-only external validation fixture, never linked or shipped with Protos.
 * LD_PRELOAD runs the constructor before the Native payload enters main.
 */
#define _POSIX_C_SOURCE 200809L
#include <errno.h>
#include <signal.h>
#include <stddef.h>
#include <unistd.h>

static const char ready[] = "TERMINAL-NATIVE-HOST-HANDLER-READY\n";
static const char received[] = "TERMINAL-NATIVE-HOST-HANDLER-SIGNAL\n";
static const char preserved[] = "TERMINAL-NATIVE-HOST-HANDLER-PASS\n";
static const char failed[] = "TERMINAL-NATIVE-HOST-HANDLER-FAIL\n";

/* Each marker fits in one atomic pipe write. No stdio or allocation is used,
 * including on the signal path; an interrupted write has transferred no bytes.
 */
static int emit(const char *marker, size_t length) {
    ssize_t written;
    do {
        written = write(STDERR_FILENO, marker, length);
    } while (written < 0 && errno == EINTR);
    return written == (ssize_t) length;
}

static void host_winch(int signal_number) {
    int saved_errno = errno;
    (void) signal_number;
    (void) emit(received, sizeof(received) - 1);
    errno = saved_errno;
}

__attribute__((constructor)) static void install_host_handler(void) {
    struct sigaction action = {0};
    action.sa_handler = host_winch;
    if (sigemptyset(&action.sa_mask) != 0 || sigaction(SIGWINCH, &action, NULL) != 0) {
        (void) emit(failed, sizeof(failed) - 1);
        _exit(125);
    }
    if (!emit(ready, sizeof(ready) - 1)) {
        _exit(125);
    }
}

__attribute__((destructor)) static void verify_host_handler(void) {
    struct sigaction current;
    /* Query only: never reinstall or forward a handler during Screen use. */
    if (sigaction(SIGWINCH, NULL, &current) != 0 ||
            (current.sa_flags & SA_SIGINFO) != 0 || current.sa_handler != host_winch) {
        (void) emit(failed, sizeof(failed) - 1);
        _exit(125);
    }
    if (!emit(preserved, sizeof(preserved) - 1)) {
        _exit(125);
    }
}
