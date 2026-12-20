package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * What a walk against the edges reached from one changed symbol, in the revision of {@link ChangedSymbol#side()}.
 *
 * @param reached each symbol once, by its shortest path, nearest first
 * @param truncated whether a fan-out, node or row limit cut the walk
 */
public record SeedReach(ChangedSymbol seed, List<ReachedSymbol> reached, boolean truncated) {

    public SeedReach {
        Objects.requireNonNull(seed, "seed");
        reached = List.copyOf(reached);
    }
}
