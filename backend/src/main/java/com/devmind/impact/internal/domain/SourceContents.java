package com.devmind.impact.internal.domain;

/** Reads the stored content of a file of either revision of an analysis. */
@FunctionalInterface
public interface SourceContents {

    /**
     * Returns the file's stored content (LF-normalized and redacted, as indexed).
     *
     * @throws IllegalStateException if the revision has no file at {@code path}
     */
    String read(Side side, String path);
}
