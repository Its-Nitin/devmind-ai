package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Lines a finding rests on, in one revision: a symbol, or an edit of the diff.
 *
 * @param symbolKey the symbol at those lines; for an edit, the innermost symbol it overlaps, or null when it's
 *     outside every symbol (an import, say)
 */
public record EvidenceRef(Side side, @Nullable String symbolKey, String path, int startLine, int endLine) {

    public EvidenceRef {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(path, "path");
    }

    public static EvidenceRef of(Side side, RevisionSymbol symbol) {
        return new EvidenceRef(side, symbol.symbolKey(), symbol.path(), symbol.startLine(), symbol.endLine());
    }
}
