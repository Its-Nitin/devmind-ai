package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.Objects;

/** A symbol a finding rests on, at its lines in one revision. */
public record EvidenceRef(Side side, String symbolKey, String path, int startLine, int endLine) {

    public EvidenceRef {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(symbolKey, "symbolKey");
        Objects.requireNonNull(path, "path");
    }

    public static EvidenceRef of(Side side, RevisionSymbol symbol) {
        return new EvidenceRef(side, symbol.symbolKey(), symbol.path(), symbol.startLine(), symbol.endLine());
    }
}
