package io.github.watchlink.healthsync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Single session ordered framing, bounded before allocation. */
public final class ChunkAccumulator {
    public static final int CHUNK_SIZE = 48 * 1024;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private int next;
    private boolean finished;
    public synchronized void append(int index, byte[] chunk) throws IOException {
        if (finished || index != next || chunk == null || chunk.length == 0 || chunk.length > CHUNK_SIZE
                || bytes.size() + chunk.length > SyncBatch.MAX_BYTES) throw new IOException("INVALID_CHUNK");
        bytes.write(chunk); next++;
    }
    public synchronized byte[] finish(int count) throws IOException {
        if (finished || count != next || count == 0) throw new IOException("INVALID_CHUNK_COUNT");
        finished = true;
        return bytes.toByteArray();
    }
}
