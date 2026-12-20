package com.devmind.indexing.internal.domain;

import java.util.List;
import java.util.Set;

/**
 * What a bounded traversal reached from its seeds (M5 step 3), nearest first. Seeds aren't listed.
 *
 * @param reached each symbol once, by its shortest path (ties broken by lowest edge IDs, so the result is stable)
 * @param fanOutTruncated symbols, seeds included, that had more neighbors than {@link TraversalLimits#maxFanOut}; only
 *     the first ones by edge ID were followed
 * @param truncated whether any bound cut the result: a fan-out, the node limit or the row limit
 */
public record Traversal(List<Reached> reached, Set<Long> fanOutTruncated, boolean truncated) {

    public Traversal {
        reached = List.copyOf(reached);
        fanOutTruncated = Set.copyOf(fanOutTruncated);
    }

    /**
     * A symbol reached from a seed.
     *
     * @param symbolId internal {@code code_symbol.id}
     * @param seedId the seed its path starts at
     * @param depth hops from that seed, the nearest one, at least 1
     * @param edgePath the {@code symbol_edge} IDs of the path from that seed, in walking order
     */
    public record Reached(long symbolId, long seedId, int depth, List<Long> edgePath) {

        public Reached {
            edgePath = List.copyOf(edgePath);
        }
    }
}
