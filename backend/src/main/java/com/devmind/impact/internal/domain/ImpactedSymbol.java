package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.List;
import java.util.Objects;

/**
 * A symbol that depends on a change, by its shortest path from any changed symbol (an {@code impacted_symbol} row,
 * step 9).
 *
 * @param side the revision the symbol was reached in: head, or base for what used a deleted symbol
 * @param seedKey the key of the changed symbol the path starts at
 */
public record ImpactedSymbol(RevisionSymbol symbol, Side side, int depth, String seedKey, List<PathHop> path) {

    public ImpactedSymbol {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(seedKey, "seedKey");
        path = List.copyOf(path);
    }
}
