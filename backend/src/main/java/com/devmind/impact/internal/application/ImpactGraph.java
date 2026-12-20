package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.ChangedSymbol;
import com.devmind.impact.internal.domain.HttpContractRule;
import com.devmind.impact.internal.domain.PathHop;
import com.devmind.impact.internal.domain.ReachedSymbol;
import com.devmind.impact.internal.domain.SeedReach;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.domain.SymbolTable;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.GraphDirection;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolGraphApi;
import com.devmind.indexing.SymbolGraphApi.GraphHop;
import com.devmind.indexing.SymbolGraphApi.GraphNode;
import com.devmind.indexing.SymbolGraphApi.GraphTraversal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The graph lookups of an analysis, over indexing's {@link SymbolGraphApi} (M5 step 6). Each changed symbol is walked
 * on its own, so every reached symbol keeps the change it depends on: a shared walk would list a symbol once, from
 * whichever seed is nearest, and lose the others.
 */
@Component
class ImpactGraph {

    private final SymbolGraphApi graph;

    ImpactGraph(SymbolGraphApi graph) {
        this.graph = graph;
    }

    /** The revisions of an analysis: internal IDs and their symbols. */
    record Revisions(long baseRevisionId, SymbolTable base, long headRevisionId, SymbolTable head) {

        long revisionId(Side side) {
            return side == Side.HEAD ? headRevisionId : baseRevisionId;
        }

        SymbolTable table(Side side) {
            return side == Side.HEAD ? head : base;
        }
    }

    /**
     * Walks back from each seed (callers, referrers and overrides, the configured relations) in its own revision:
     * head, or base for a deleted symbol.
     */
    List<SeedReach> reach(List<ChangedSymbol> seeds, Revisions revisions, int depth) {
        List<SeedReach> reaches = new ArrayList<>();
        for (ChangedSymbol seed : seeds) {
            Side side = seed.side();
            SymbolTable table = revisions.table(side);
            GraphTraversal traversal = graph.traverse(
                    revisions.revisionId(side), Set.of(seed.current().id()), GraphDirection.IN, Set.of(), depth);
            List<ReachedSymbol> reached = new ArrayList<>();
            for (GraphNode node : traversal.reached()) {
                RevisionSymbol symbol = table.byId(node.symbolId());
                if (symbol != null) {
                    reached.add(new ReachedSymbol(
                            symbol,
                            node.depth(),
                            node.path().stream().map(hop -> hop(hop, table)).toList()));
                }
            }
            reaches.add(new SeedReach(seed, reached, traversal.truncated()));
        }
        return reaches;
    }

    /** The direct callers in base of each of {@code symbols} (base symbols), by symbol ID; none are left out. */
    Map<Long, List<RevisionSymbol>> directCallers(Revisions revisions, Collection<RevisionSymbol> symbols) {
        Map<Long, List<RevisionSymbol>> callers = new LinkedHashMap<>();
        for (RevisionSymbol symbol : symbols) {
            List<RevisionSymbol> found =
                    neighbors(revisions.baseRevisionId(), revisions.base(), symbol, EdgeRelation.CALLS);
            if (!found.isEmpty()) {
                callers.put(symbol.id(), found);
            }
        }
        return callers;
    }

    /** The head methods with an HTTP mapping that use each of {@code types} (head types), by type key. */
    Map<String, List<RevisionSymbol>> mappingReferrers(Revisions revisions, Collection<RevisionSymbol> types) {
        Map<String, List<RevisionSymbol>> referrers = new LinkedHashMap<>();
        for (RevisionSymbol type : types) {
            List<RevisionSymbol> endpoints =
                    neighbors(revisions.headRevisionId(), revisions.head(), type, EdgeRelation.REFERENCES).stream()
                            .filter(HttpContractRule::isMapped)
                            .toList();
            if (!endpoints.isEmpty()) {
                referrers.put(type.symbolKey(), endpoints);
            }
        }
        return referrers;
    }

    private List<RevisionSymbol> neighbors(
            long revisionId, SymbolTable table, RevisionSymbol symbol, EdgeRelation relation) {
        List<RevisionSymbol> found = new ArrayList<>();
        for (GraphNode node : graph.traverse(revisionId, Set.of(symbol.id()), GraphDirection.IN, Set.of(relation), 1)
                .reached()) {
            RevisionSymbol neighbor = table.byId(node.symbolId());
            if (neighbor != null) {
                found.add(neighbor);
            }
        }
        return found;
    }

    private static PathHop hop(GraphHop hop, SymbolTable table) {
        return new PathHop(
                hop.sourceId(),
                key(table, hop.sourceId()),
                hop.targetId(),
                key(table, hop.targetId()),
                hop.relation(),
                hop.provenance());
    }

    /** Hops are edges of the revision the table holds, so their symbols are there. */
    private static String key(SymbolTable table, long id) {
        RevisionSymbol symbol = table.byId(id);
        if (symbol == null) {
            throw new IllegalStateException("Symbol " + id + " of a walk is missing from its revision.");
        }
        return symbol.symbolKey();
    }
}
