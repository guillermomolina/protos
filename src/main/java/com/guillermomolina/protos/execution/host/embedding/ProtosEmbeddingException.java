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

import com.oracle.truffle.api.exception.AbstractTruffleException;
import com.oracle.truffle.api.interop.ExceptionType;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.oracle.truffle.api.source.SourceSection;

/**
 * PLAT054 host-facing refusal of a standard Polyglot embedding entry: an invalid Core override, a
 * terminated Process, or an unsafe concurrent RootActor entry.
 *
 * <p>This is not a Protos Error and carries no guest value. It is an {@link
 * AbstractTruffleException} only so the Polyglot host receives it as an ordinary {@code
 * PolyglotException} rather than as an internal implementation failure. No guest code observes it:
 * it is raised only at a host entry boundary, before guest execution begins.
 */
@ExportLibrary(InteropLibrary.class)
final class ProtosEmbeddingException extends AbstractTruffleException {
    private static final long serialVersionUID = 1L;

    private final transient SourceSection sourceLocation;
    private final boolean incompleteSource;

    ProtosEmbeddingException(String message) {
        this(message, null, false);
    }

    ProtosEmbeddingException(
            String message, SourceSection sourceLocation, boolean incompleteSource) {
        super(message);
        this.sourceLocation = sourceLocation;
        this.incompleteSource = incompleteSource;
    }

    @ExportMessage
    boolean isException() {
        return true;
    }

    @ExportMessage
    RuntimeException throwException() {
        throw this;
    }

    @ExportMessage
    ExceptionType getExceptionType() {
        return sourceLocation == null
                ? ExceptionType.RUNTIME_ERROR
                : ExceptionType.PARSE_ERROR;
    }

    @ExportMessage
    boolean isExceptionIncompleteSource() {
        return incompleteSource;
    }

    @ExportMessage
    boolean hasExceptionMessage() {
        return true;
    }

    @ExportMessage
    String getExceptionMessage() {
        return getMessage();
    }

    @ExportMessage
    boolean hasSourceLocation() {
        return sourceLocation != null;
    }

    @ExportMessage
    SourceSection getSourceLocation() throws UnsupportedMessageException {
        if (sourceLocation == null) {
            throw UnsupportedMessageException.create();
        }
        return sourceLocation;
    }
}
