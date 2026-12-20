package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A path that differs between the base and head revisions.
 *
 * @param path the head path; the base path for {@link Kind#DELETED}
 * @param previousPath the base path of a {@link Kind#RENAMED} file; null otherwise
 * @param hunks the line edits of a {@link Kind#MODIFIED} file; empty for the other kinds
 */
public record FileChange(String path, Kind kind, @Nullable String previousPath, List<Hunk> hunks) {

    /** How a path changed. */
    public enum Kind {
        ADDED,
        DELETED,
        /** Same path, another blob. */
        MODIFIED,
        /** The same blob under another path: no content change, so no symbol change. */
        RENAMED
    }

    public FileChange {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(kind, "kind");
        hunks = List.copyOf(hunks);
    }
}
