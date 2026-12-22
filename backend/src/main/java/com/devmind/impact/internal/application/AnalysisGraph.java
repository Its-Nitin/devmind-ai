package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.Side;
import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.SymbolKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The changed symbols and what depends on them, as a graph for the UI (M5 step 9): the changed symbols first, then
 * the impacted ones nearest first, up to a node limit, with the edges of their impact paths between included nodes.
 *
 * @param truncated whether nodes were left out, here or by a limit of the analysis itself
 */
public record AnalysisGraph(List<Node> nodes, List<Edge> edges, boolean truncated) {

    public AnalysisGraph {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    /** Whether a node is a change or depends on one. */
    public enum Role {
        CHANGED,
        IMPACTED
    }

    /**
     * A symbol in one revision.
     *
     * @param id unique within the graph: the side and the symbol key, e.g. {@code HEAD:a.B#f()}
     * @param changeType for a changed symbol; null for an impacted one
     * @param depth hops from the nearest change; 0 for a changed symbol
     */
    public record Node(
            String id,
            String symbolKey,
            Side side,
            SymbolKind kind,
            String path,
            int startLine,
            int endLine,
            Role role,
            @Nullable ChangeType changeType,
            int depth,
            boolean test) {}

    /**
     * An edge of the index, in its own direction, between two nodes of the same side.
     *
     * @param source the node ID of the edge's source
     * @param target the node ID of its target
     */
    public record Edge(String source, String target, EdgeRelation relation, EdgeProvenance provenance) {}
}
