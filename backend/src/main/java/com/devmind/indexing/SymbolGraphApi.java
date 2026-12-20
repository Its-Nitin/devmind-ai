package com.devmind.indexing;

import java.util.List;
import java.util.Set;

/**
 * Bounded walks over a revision's symbol graph (M5 steps 3 and 4), for graph expansion in retrieval and for impact
 * analysis. Doesn't check access: the caller has authorized the project with {@code ProjectAccessPolicy} (SEC-1) and
 * resolved the revision with {@link IndexingApi#readyRevision}. Fan-out, node and row limits come from {@code
 * devmind.indexing.graph}; {@code LLM_INFERRED} edges are never followed (AI-12).
 */
public interface SymbolGraphApi {

    /**
     * Walks the revision's edges from {@code seedSymbolIds}. {@code OVERRIDES} edges are followed both ways, so a call
     * to an interface method reaches its implementations and the reverse, but never two in a row.
     *
     * @param revisionId internal revision ID, from {@link IndexedRevision#revisionId()}
     * @param seedSymbolIds internal {@code code_symbol} IDs of the revision; others reach nothing
     * @param direction {@link GraphDirection#IN} for what depends on the seeds, {@link GraphDirection#OUT} for what
     *     they depend on
     * @param relations the relations to follow; empty for the configured default set
     * @param depth hops, at least 1; above the configured maximum it's lowered to it
     * @return each reached symbol once, by its shortest path, nearest first; seeds aren't listed
     * @throws IllegalArgumentException if {@code depth} is below 1
     */
    GraphTraversal traverse(
            long revisionId, Set<Long> seedSymbolIds, GraphDirection direction, Set<EdgeRelation> relations, int depth);

    /**
     * What a walk reached.
     *
     * @param truncated whether a fan-out, node or row limit cut it: some symbols may be missing, so treat the result
     *     as incomplete (an unknown in reports, architecture §9)
     */
    record GraphTraversal(List<GraphNode> reached, boolean truncated) {

        public GraphTraversal {
            reached = List.copyOf(reached);
        }
    }

    /**
     * A symbol reached from a seed.
     *
     * @param symbolId internal {@code code_symbol} ID
     * @param seedId the seed its path starts at
     * @param depth hops from that seed, at least 1
     * @param path the edges walked from the seed, in order
     */
    record GraphNode(long symbolId, long seedId, int depth, List<GraphHop> path) {

        public GraphNode {
            path = List.copyOf(path);
        }
    }

    /**
     * An edge of a path, in its own direction (source → target), whichever way the walk went.
     *
     * @param line where the source uses the target, 1-based, in the source's file
     */
    record GraphHop(long sourceId, long targetId, EdgeRelation relation, EdgeProvenance provenance, int line) {}
}
