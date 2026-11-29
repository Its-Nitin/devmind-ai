package com.devmind.retrieval.internal.domain;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A chunk as packing sees it.
 *
 * @param path the first of its blob's paths in the revision
 * @param symbolId its {@code code_symbol} ID; null for text windows
 * @param symbolKey that symbol's key; null for text windows
 * @param startLine first line, 1-based
 * @param endLine last line, inclusive
 */
public record ChunkDetail(
        long chunkId,
        String path,
        @Nullable Long symbolId,
        @Nullable String symbolKey,
        int startLine,
        int endLine,
        String header,
        String content) {

    /** @throws NullPointerException if a non-null component is null */
    public ChunkDetail {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(content, "content");
    }

    /** Whether packing may merge this chunk with {@code other}: same file, same symbol (or both text windows). */
    boolean mergeableWith(ChunkDetail other) {
        return path.equals(other.path) && Objects.equals(symbolId, other.symbolId);
    }

    /** Leaves out the text, which is source code (OBS-3). */
    @Override
    public String toString() {
        return "ChunkDetail[" + chunkId + ", " + path + ":" + startLine + "-" + endLine + "]";
    }
}
