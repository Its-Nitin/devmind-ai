package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.List;
import java.util.Objects;

/**
 * A symbol that depends on a changed symbol.
 *
 * @param depth hops from the changed symbol, at least 1
 * @param path the edges from the dependent symbol's side, in walk order (nearest the change first)
 */
public record ReachedSymbol(RevisionSymbol symbol, int depth, List<PathHop> path) {

    public ReachedSymbol {
        Objects.requireNonNull(symbol, "symbol");
        path = List.copyOf(path);
    }
}
