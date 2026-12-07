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

import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestSurfaceProjection.ToolingProjection;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosPrelude;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.oracle.truffle.api.TruffleContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;

/**
 * Test access to the production Protos compiler frontend of one ordinary language Context.
 *
 * <p>The frontend is the one the Context itself owns and uses for compilation; this adapter only
 * enters the requesting Context around each operation, because the production owner is always
 * used from an entered requesting Context. Nothing here replaces, wraps or instruments the
 * production owner, which has no test-only API: its private lifecycle state, lock and compiler
 * activation are read reflectively here, in test code only. The activation reached that way is
 * used solely inside {@link #withCompilerEntered}, through the ordinary module runtime and
 * Closure invocation, and no guest value it yields leaves the private Context. That access
 * exists for the temporary differential tests and the explicit seed-regeneration maintenance
 * case.
 */
final class ProtosFrontendTestOwner implements AutoCloseable {
    private final Context context;
    private final ProtosLanguageContext owner;
    private final ProtosCompilerFrontend frontend;

    private ProtosFrontendTestOwner(Context context) {
        this.context = context;
        context.initialize(ProtosLanguage.ID);
        context.enter();
        try {
            owner = ProtosLanguageContext.current();
            frontend = owner.compilerFrontendForRuntime();
        } finally {
            context.leave();
        }
    }

    /** One fresh ordinary Context with no options and its frontend. */
    static ProtosFrontendTestOwner open() {
        return open(Map.of());
    }

    static ProtosFrontendTestOwner open(Map<String, String> options) {
        Context.Builder builder = Context.newBuilder(ProtosLanguage.ID);
        options.forEach(builder::option);
        return new ProtosFrontendTestOwner(builder.build());
    }

    static ProtosFrontendTestOwner open(Engine engine) {
        return new ProtosFrontendTestOwner(
                Context.newBuilder(ProtosLanguage.ID)
                        .engine(engine)
                        .build());
    }

    Context context() {
        return context;
    }

    ProtosLanguageContext owner() {
        return owner;
    }

    ProtosCompilerFrontend frontend() {
        return frontend;
    }

    private Object field(String name) {
        try {
            Field field = ProtosCompilerFrontend.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(frontend);
        } catch (ReflectiveOperationException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    /** The name of the owner's lifecycle state. */
    String state() {
        return String.valueOf(field("state"));
    }

    boolean isReady() {
        return "READY".equals(state());
    }

    boolean isTerminal() {
        return "CLOSED".equals(state()) || "FAILED".equals(state());
    }

    String failure() {
        return (String) field("failure");
    }

    /** Whether the owner still references compiler-owned state (private Context, activation). */
    boolean retainsCompilerState() {
        return field("compiler") != null || field("initializing") != null;
    }

    /** Whether {@code thread} waits for the owner-local exclusion. */
    boolean waitsForOwner(Thread thread) {
        return ((ReentrantLock) field("lock")).hasQueuedThread(thread);
    }

    private Object compilerComponent(String name) {
        Object compiler = field("compiler");
        if (compiler == null) {
            throw new IllegalStateException("the owner is not ready: " + state());
        }
        try {
            Method accessor = compiler.getClass().getDeclaredMethod(name);
            accessor.setAccessible(true);
            return accessor.invoke(compiler);
        } catch (ReflectiveOperationException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    /** The private compiler activation; must be used inside {@link #withCompilerEntered}. */
    private ProtosActivation activation() {
        return (ProtosActivation) compilerComponent("activation");
    }

    /** The private compiler Context handle, while ready or initializing (for closure checks). */
    TruffleContext privateContext() {
        Object initializing = field("initializing");
        return initializing != null ? (TruffleContext) initializing : (TruffleContext) compilerComponent("context");
    }

    <T> T inOwner(Supplier<T> action) {
        context.enter();
        try {
            return action.get();
        } finally {
            context.leave();
        }
    }

    /** Runs {@code action} with the private compiler Context entered. */
    <T> T withCompilerEntered(Supplier<T> action) {
        return inOwner(() -> frontend.withCompilerEntered(action));
    }

    SurfaceSequence recognize(String text) {
        return inOwner(() -> frontend.recognizeText(text));
    }

    ToolingProjection parseTooling(String text) {
        return inOwner(() -> frontend.recognizeTooling(text));
    }

    LexicalProjection lex(String text) {
        return inOwner(() -> frontend.recognizeLexical(text));
    }

    /** Loads trusted module {@code key} in the private activation; inside {@link #withCompilerEntered}. */
    ProtosObjectValue moduleEntered(ProtosModuleKey key) {
        return ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(key, activation());
    }

    /** Invokes {@code operation} of module {@code key}; inside {@link #withCompilerEntered}. */
    Object invokeEntered(ProtosModuleKey key, String operation, List<Object> arguments) {
        if (!(moduleEntered(key).readLocalSlot(operation).orElse(null) instanceof ProtosClosureValue closure)) {
            throw new IllegalStateException(key.canonicalId() + " has no operation " + operation);
        }
        return ProtosClosureInvoker.invoke(closure, arguments, activation());
    }

    /** The public Parser module; inside {@link #withCompilerEntered}. */
    ProtosObjectValue parserModule() {
        return moduleEntered(ProtosCompilerFrontend.PARSER);
    }

    /** The private Prelude; inside {@link #withCompilerEntered}. */
    ProtosPrelude preludeEntered() {
        return activation().prelude().orElseThrow();
    }

    /** Must be called inside {@link #withCompilerEntered}. */
    RuntimeException translate(ProtosSignalException signal, String text) {
        return frontend.translate(signal, text);
    }

    /** The trusted packaged root the frontend admits its sources from. */
    Path trustedRoot() {
        return inOwner(() -> {
            try {
                return ProtosCoreResource.unpackedRootForRuntime(owner.env());
            } catch (IOException unavailable) {
                throw new UncheckedIOException(unavailable);
            }
        });
    }

    /** The packaged inventory lines, as the test reads them. */
    List<String> manifest() {
        try {
            String text = Files.readString(
                    trustedRoot().resolve(ProtosCompilerFrontend.MANIFEST), StandardCharsets.UTF_8);
            return List.of(text.substring(0, text.length() - 1).split("\n", -1));
        } catch (IOException unavailable) {
            throw new UncheckedIOException(unavailable);
        }
    }

    /** Exact characters of one trusted packaged source. */
    String trustedText(String identity) {
        try {
            return Files.readString(
                    trustedRoot().resolve(identity.substring(ProtosCompilerFrontend.IDENTITY_PREFIX.length())),
                    StandardCharsets.UTF_8);
        } catch (IOException unavailable) {
            throw new UncheckedIOException(unavailable);
        }
    }

    @Override
    public void close() {
        context.close();
    }
}
