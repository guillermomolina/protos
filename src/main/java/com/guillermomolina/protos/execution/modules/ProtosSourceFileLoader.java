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

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

public final class ProtosSourceFileLoader {
    public ProtosSourceFileLoader() {}

    public CallTarget load(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        String characters = Files.readString(path, StandardCharsets.UTF_8);

        ProtosLanguageContext context = enteredContext();
        Source source =
                context.materializeFileSource(path, characters);
        return context.compileAdmittedSource(source);
    }

    /**
     * Loads the Core source {@code relative} of the selected Core directory {@code
     * coreDirectory} for the real Core bootstrap. The file is read and its Source materialized
     * exactly as by {@link #load}; its admitted prepared code runs when its standard identity
     * and content select it, and otherwise it is compiled ordinarily.
     */
    CallTarget loadCore(Path coreDirectory, String relative) throws IOException {
        Objects.requireNonNull(coreDirectory, "coreDirectory");
        Objects.requireNonNull(relative, "relative");
        Path path = coreDirectory.resolve(relative);
        String characters = Files.readString(path, StandardCharsets.UTF_8);

        ProtosLanguageContext context = enteredContext();
        Source source =
                context.materializeFileSource(path, characters);
        CallTarget prepared = context.preparedCoreCodeOrNull(coreDirectory, relative, source);
        return prepared != null ? prepared : context.compileAdmittedSource(source);
    }

    private static ProtosLanguageContext enteredContext() {
        ProtosLanguageContext context =
                ProtosLanguageContext.currentIfEnteredForRuntime();
        if (context == null
                || !(ProtosPolyglotExecutionContext.hasEnteredContextForRuntime()
                        || context.isCompilerContextForRuntime())) {
            throw new IllegalStateException(
                    "source-file loading requires an entered Protos host Context");
        }
        return context;
    }
}
