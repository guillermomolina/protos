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

import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * One selected provider resource. The channel is bound to the resource chosen by the open, so
 * later namespace changes never retarget it; positions are explicit per operation.
 *
 * <p>Shared by the embedded Context Filesystem custody and the ordinary controlled-namespace
 * custody. It implements every optional File resource interface, but only the {@link
 * ProtosFileFlow.Capabilities} descriptor published with it decides which operations a File
 * exposes: each custody advertises exactly the access it acquired and the optional operations it
 * has established for its provider.
 */
final class ProtosSelectedChannelResource
        implements ProtosFileFlow.ReadableResource,
                ProtosFileFlow.WritableResource,
                ProtosFileFlow.SeekableResource,
                ProtosFileFlow.SizedResource,
                ProtosFileFlow.TruncatableResource,
                ProtosFileFlow.SyncableResource {
    private static final int MAX_READ_CHUNK = 64 * 1024;
    private static final ProtosFileFlow.Cancellation NO_FILE_CANCELLATION = () -> {};

    private final Consumer<ProtosSelectedChannelResource> unregister;
    private final SeekableByteChannel channel;
    /* Guarded by this. */
    private boolean closed;

    /**
     * @param unregister removes this resource from the custody that registered it; it is
     *     called at most by {@link #close} and {@link #release} and must not block
     */
    ProtosSelectedChannelResource(
            Consumer<ProtosSelectedChannelResource> unregister, SeekableByteChannel channel) {
        this.unregister = Objects.requireNonNull(unregister, "unregister");
        this.channel = Objects.requireNonNull(channel, "channel");
    }

    @Override
    public synchronized ProtosFileFlow.Cancellation readAt(
            long position, int maxBytes, ProtosFileFlow.ReadCompletion completion) {
        Objects.requireNonNull(completion, "completion");
        if (closed || !representable(position) || maxBytes <= 0) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        ByteBuffer buffer = ByteBuffer.allocate(Math.min(maxBytes, MAX_READ_CHUNK));
        try {
            channel.position(position);
            int read = channel.read(buffer);
            if (read < 0) {
                completion.eof();
            } else if (read == 0) {
                completion.failed();
            } else {
                byte[] bytes = new byte[read];
                buffer.flip();
                buffer.get(bytes);
                completion.data(bytes);
            }
        } catch (IOException | RuntimeException failure) {
            completion.failed();
        }
        return NO_FILE_CANCELLATION;
    }

    /**
     * Positioned write through the selected channel. Growth belongs to the provider's
     * write operation; no separate gap writes or compensating truncation may modify
     * contributions made through independently selected Files.
     */
    @Override
    @TruffleBoundary
    public synchronized ProtosFileFlow.Cancellation writeAt(
            long position, byte[] bytes, ProtosFileFlow.WriteCompletion completion) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(completion, "completion");
        if (closed || !representable(position)) {
            completion.failed(0);
            return NO_FILE_CANCELLATION;
        }
        if (bytes.length == 0) {
            completion.succeeded();
            return NO_FILE_CANCELLATION;
        }

        try {
            channel.position(position);
        } catch (IOException | RuntimeException failure) {
            completion.failed(0);
            return NO_FILE_CANCELLATION;
        }

        ByteBuffer buffer = ByteBuffer.wrap(bytes);

        if (!completion.commitFirstContribution()) {
            return NO_FILE_CANCELLATION;
        }

        while (buffer.hasRemaining()) {
            try {
                if (channel.write(buffer) <= 0) {
                    completion.failed(buffer.position());
                    return NO_FILE_CANCELLATION;
                }
            } catch (NonWritableChannelException denied) {
                completion.failed(buffer.position());
                return NO_FILE_CANCELLATION;
            } catch (IOException | RuntimeException failure) {
                // A failed provider write need not report its exact contribution.
                completion.failedWithUnknownProgress();
                return NO_FILE_CANCELLATION;
            }
        }

        completion.succeeded();
        return NO_FILE_CANCELLATION;
    }

    @Override
    public synchronized ProtosFileFlow.Cancellation endPosition(
            ProtosFileFlow.IntegerCompletion completion) {
        return size(completion);
    }

    @Override
    public synchronized ProtosFileFlow.Cancellation size(
            ProtosFileFlow.IntegerCompletion completion) {
        Objects.requireNonNull(completion, "completion");
        if (closed) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        long size;
        try {
            size = channel.size();
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        completion.succeeded(size);
        return NO_FILE_CANCELLATION;
    }

    /** One provider truncation: never extends, and a no-op commits nothing. */
    @Override
    public synchronized ProtosFileFlow.Cancellation truncate(
            long size, ProtosFileFlow.ChangeCompletion completion) {
        Objects.requireNonNull(completion, "completion");
        if (closed || size < 0) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        try {
            long current = channel.size();
            if (size >= current) {
                completion.succeeded();
                return NO_FILE_CANCELLATION;
            }
            if (!completion.commitChange()) {
                return NO_FILE_CANCELLATION;
            }
            channel.truncate(size);
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        completion.succeeded();
        return NO_FILE_CANCELLATION;
    }

    /** Advertised only for a provider {@link FileChannel}, whose force is a durability barrier. */
    @Override
    public synchronized ProtosFileFlow.Cancellation sync(
            ProtosFileFlow.SyncCompletion completion) {
        Objects.requireNonNull(completion, "completion");
        if (closed || !(channel instanceof FileChannel file)) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        if (!completion.commitDurability()) {
            return NO_FILE_CANCELLATION;
        }
        try {
            file.force(true);
        } catch (IOException | RuntimeException failure) {
            completion.failed();
            return NO_FILE_CANCELLATION;
        }
        completion.succeeded();
        return NO_FILE_CANCELLATION;
    }

    @Override
    public void close(ProtosFileFlow.CloseCompletion completion) {
        Objects.requireNonNull(completion, "completion");
        synchronized (this) {
            if (closed) {
                completion.succeeded();
                return;
            }
            closed = true;
        }
        unregister.accept(this);
        if (ProtosHostResourceClose.closePhysically(channel)) {
            completion.succeeded();
        } else {
            completion.failed();
        }
    }

    /**
     * Custody release: an untransferred open result, or revocation at the terminal boundary.
     * It does not take this resource's monitor, so it never waits on an in-flight operation;
     * closing the channel makes that operation fail.
     */
    void release() {
        unregister.accept(this);
        try {
            channel.close();
        } catch (IOException | RuntimeException ignored) {
            // Custody cleanup cannot create a new portable File result.
        }
    }

    private static boolean representable(long position) {
        return position >= 0;
    }
}
