package com.devmind.indexing.internal.application;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.GraphDirection;
import com.devmind.indexing.SymbolGraphApi;
import com.devmind.indexing.internal.domain.Traversal;
import com.devmind.indexing.internal.domain.Traversal.Reached;
import com.devmind.indexing.internal.domain.TraversalLimits;
import com.devmind.indexing.internal.persistence.GraphQueries;
import com.devmind.indexing.internal.persistence.GraphQueries.EdgeRow;
import com.devmind.indexing.internal.persistence.GraphQueries.WalkRow;
import com.devmind.indexing.internal.persistence.RevisionReadRows.SymbolSummary;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bounded traversal of a revision's symbol graph (M5 step 3), and {@link SymbolGraphApi} for the other modules (step
 * 4). Takes internal revision and symbol IDs and checks no access: callers have authorized the project (SEC-1) and
 * resolved the revision (DB-7) first. The edges are indexing's tables, so the traversal lives here.
 */
@Service
public class SymbolGraph implements SymbolGraphApi {

    private final GraphQueries queries;
    private final GraphProperties properties;

    SymbolGraph(GraphQueries queries, GraphProperties properties) {
        this.queries = queries;
        this.properties = properties;
    }

    /** One edge of a path, in the edge's own direction (source → target), whichever way the walk went. */
    public record Hop(UUID from, UUID to, EdgeRelation relation, EdgeProvenance provenance, int line) {}

    /**
     * A symbol reached from the seed, with the path that reached it.
     *
     * @param fanOutTruncated whether the symbol had more neighbors than were followed
     */
    public record Neighbor(SymbolSummary symbol, int depth, boolean fanOutTruncated, List<Hop> path) {

        public Neighbor {
            path = List.copyOf(path);
        }
    }

    /**
     * What a traversal reached, nearest first.
     *
     * @param truncated whether any bound cut it (see {@link Traversal#truncated()})
     */
    public record Neighborhood(List<Neighbor> neighbors, boolean truncated) {

        public Neighborhood {
            neighbors = List.copyOf(neighbors);
        }
    }

    /** The configured bounds, {@code devmind.indexing.graph}. */
    public TraversalLimits defaultLimits() {
        return properties.limits();
    }

    /** The configured bounds with {@code depth} (capped at the maximum) and {@code relations} (empty: the default). */
    TraversalLimits limits(int depth, Set<EdgeRelation> relations) {
        if (depth < 1) {
            throw new IllegalArgumentException("A walk goes at least one hop.");
        }
        TraversalLimits defaults = defaultLimits();
        return defaults.with(
                Math.min(depth, defaults.maxDepth()), relations.isEmpty() ? defaults.relations() : relations);
    }

    @Override
    @Transactional(readOnly = true)
    public GraphTraversal traverse(
            long revisionId,
            Set<Long> seedSymbolIds,
            GraphDirection direction,
            Set<EdgeRelation> relations,
            int depth) {
        Traversal traversal = traverse(revisionId, seedSymbolIds, direction, limits(depth, relations));
        Set<Long> edgeIds = new HashSet<>();
        traversal.reached().forEach(node -> edgeIds.addAll(node.edgePath()));
        Map<Long, EdgeRow> edges = queries.edges(revisionId, edgeIds);
        return new GraphTraversal(
                traversal.reached().stream()
                        .map(node -> new GraphNode(
                                node.symbolId(),
                                node.seedId(),
                                node.depth(),
                                node.edgePath().stream()
                                        .map(edgeId -> {
                                            EdgeRow edge = require(edges, edgeId);
                                            return new GraphHop(
                                                    edge.sourceId(),
                                                    edge.targetId(),
                                                    edge.relation(),
                                                    edge.provenance(),
                                                    edge.line());
                                        })
                                        .toList()))
                        .toList(),
                traversal.truncated());
    }

    /**
     * Walks the revision's edges from {@code seedIds}.
     *
     * @param seedIds internal IDs of symbols of the revision
     */
    @Transactional(readOnly = true)
    public Traversal traverse(long revisionId, Set<Long> seedIds, GraphDirection direction, TraversalLimits limits) {
        if (seedIds.isEmpty()) {
            return new Traversal(List.of(), Set.of(), false);
        }
        List<WalkRow> rows = queries.walk(revisionId, seedIds, direction, limits);
        List<Reached> reached = new ArrayList<>();
        Set<Long> overflowing = new HashSet<>();
        boolean nodesCut = false;
        for (WalkRow row : rows) { // reached symbols nearest first, then the overflow markers
            if (row.overflow()) {
                overflowing.add(row.parentId());
            } else if (!seedIds.contains(row.symbolId())) {
                if (reached.size() < limits.maxNodes()) {
                    reached.add(new Reached(row.symbolId(), row.seedId(), row.depth(), row.edgePath()));
                } else {
                    nodesCut = true;
                }
            }
        }
        Set<Long> kept = new HashSet<>(seedIds);
        reached.forEach(node -> kept.add(node.symbolId()));
        overflowing.retainAll(kept); // a cut-off symbol's own overflow says nothing more
        boolean rowsCut = !rows.isEmpty() && rows.getFirst().walked() > limits.maxRows();
        return new Traversal(reached, overflowing, nodesCut || rowsCut || !overflowing.isEmpty());
    }

    /** Walks from one symbol and resolves every reached symbol and every hop of its path. */
    @Transactional(readOnly = true)
    public Neighborhood neighborhood(long revisionId, long seedId, GraphDirection direction, TraversalLimits limits) {
        Traversal traversal = traverse(revisionId, Set.of(seedId), direction, limits);
        Set<Long> edgeIds = new HashSet<>();
        traversal.reached().forEach(node -> edgeIds.addAll(node.edgePath()));
        Map<Long, EdgeRow> edges = queries.edges(revisionId, edgeIds);
        Set<Long> symbolIds = new HashSet<>();
        edges.values().forEach(edge -> {
            symbolIds.add(edge.sourceId());
            symbolIds.add(edge.targetId());
        });
        Map<Long, SymbolSummary> symbols = queries.symbols(revisionId, symbolIds);
        List<Neighbor> neighbors = traversal.reached().stream()
                .map(node -> new Neighbor(
                        require(symbols, node.symbolId()),
                        node.depth(),
                        traversal.fanOutTruncated().contains(node.symbolId()),
                        node.edgePath().stream()
                                .map(edgeId -> {
                                    EdgeRow edge = require(edges, edgeId);
                                    return new Hop(
                                            require(symbols, edge.sourceId()).publicId(),
                                            require(symbols, edge.targetId()).publicId(),
                                            edge.relation(),
                                            edge.provenance(),
                                            edge.line());
                                })
                                .toList()))
                .toList();
        return new Neighborhood(neighbors, traversal.truncated());
    }

    /** Edges and their endpoints are rows of the same revision, read in the same transaction. */
    private static <T> T require(Map<Long, T> rows, long id) {
        T row = rows.get(id);
        if (row == null) {
            throw new IllegalStateException("Graph row " + id + " is missing from its revision.");
        }
        return row;
    }
}
