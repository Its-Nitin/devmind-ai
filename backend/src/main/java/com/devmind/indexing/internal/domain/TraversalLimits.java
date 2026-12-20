package com.devmind.indexing.internal.domain;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import java.util.Set;

/**
 * Bounds and filters of one graph traversal (M5 step 3, DB-9). Whatever a bound cuts is reported as truncated, never
 * dropped silently, so reports can list it as an unknown (architecture §9).
 *
 * @param maxDepth hops from the seeds, at least 1
 * @param maxFanOut distinct neighbors followed from one symbol; past it, the symbol is marked truncated
 * @param maxNodes symbols returned, nearest first
 * @param maxRows rows the recursive walk may produce before it stops. The walk keeps every path, not only the shortest
 *     to each symbol, so this bounds the work while {@code maxNodes} bounds the answer
 * @param relations edge relations followed
 * @param provenances edge provenances followed; {@code LLM_INFERRED} only when a caller asks for it (AI-12)
 */
public record TraversalLimits(
        int maxDepth,
        int maxFanOut,
        int maxNodes,
        int maxRows,
        Set<EdgeRelation> relations,
        Set<EdgeProvenance> provenances) {

    public TraversalLimits {
        if (maxDepth < 1 || maxFanOut < 1 || maxNodes < 1 || maxRows < 1) {
            throw new IllegalArgumentException("Traversal bounds must be positive.");
        }
        if (relations.isEmpty() || provenances.isEmpty()) {
            throw new IllegalArgumentException("A traversal follows at least one relation and one provenance.");
        }
        relations = Set.copyOf(relations);
        provenances = Set.copyOf(provenances);
    }

    /** The same limits with another depth and relation set, e.g. as a request narrows them. */
    public TraversalLimits with(int depth, Set<EdgeRelation> followed) {
        return new TraversalLimits(depth, maxFanOut, maxNodes, maxRows, followed, provenances);
    }
}
