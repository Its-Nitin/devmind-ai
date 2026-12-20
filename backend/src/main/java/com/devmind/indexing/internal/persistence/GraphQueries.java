package com.devmind.indexing.internal.persistence;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.GraphDirection;
import com.devmind.indexing.internal.domain.TraversalLimits;
import com.devmind.indexing.internal.persistence.RevisionReadRows.SymbolSummary;
import java.sql.Array;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Bounded walks over a revision's {@code symbol_edge} rows (M5 step 3). Every statement is scoped to one revision
 * (DB-7); the walk has a depth limit, a {@code CYCLE} clause and a row limit (DB-9). The caller owns the transaction.
 */
@Repository
public class GraphQueries {

    private static final String WALK_IN = walk("target_symbol_id", "source_symbol_id");
    private static final String WALK_OUT = walk("source_symbol_id", "target_symbol_id");

    private static final String EDGES = """
            SELECT id, source_symbol_id, target_symbol_id, relation, provenance, line
              FROM symbol_edge
             WHERE revision_id = :revisionId AND id = ANY (CAST(:ids AS bigint[]))""";

    /** Symbols of the revision, each at the first of its paths (a blob can sit at several). */
    private static final String SYMBOLS = """
            SELECT s.id, s.public_id, s.kind, s.name, s.qualified_name, s.signature, s.start_line, s.end_line,
                   (SELECT min(rf.path) FROM revision_file rf
                     WHERE rf.revision_id = :revisionId AND rf.file_blob_id = s.file_blob_id) AS path
              FROM code_symbol s
             WHERE s.id = ANY (CAST(:ids AS bigint[]))
               AND EXISTS (SELECT 1 FROM revision_file rf
                            WHERE rf.revision_id = :revisionId AND rf.file_blob_id = s.file_blob_id)""";

    private final JdbcClient jdbc;

    public GraphQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A row of the walk: a symbol by its shortest path, or an overflow marker.
     *
     * @param seedId the seed the path starts at
     * @param parentId the symbol the last hop came from
     * @param overflow true for the one row past {@code maxFanOut} that marks {@code parentId} as truncated; its
     *     symbol isn't part of the result
     * @param edgePath the edges walked from a seed, in order
     * @param walked rows the walk produced past the seeds, cycles left out. At most {@code maxRows + 1} are read, and
     *     the extra one only tells that the walk was cut, so a cut walk can return one symbol more than the limit
     */
    public record WalkRow(
            long symbolId, long seedId, long parentId, int depth, boolean overflow, List<Long> edgePath, long walked) {

        public WalkRow {
            edgePath = List.copyOf(edgePath);
        }
    }

    /** A {@code symbol_edge} row between two symbols of the revision. */
    public record EdgeRow(
            long id, long sourceId, long targetId, EdgeRelation relation, EdgeProvenance provenance, int line) {}

    /**
     * Walks from {@code seedIds}, at most {@code limits.maxDepth()} hops. Returns each reached symbol once, by its
     * shortest path, plus one overflow row per symbol whose fan-out was cut; nearest first, overflow rows last.
     */
    public List<WalkRow> walk(
            long revisionId, Collection<Long> seedIds, GraphDirection direction, TraversalLimits limits) {
        return jdbc.sql(direction == GraphDirection.IN ? WALK_IN : WALK_OUT)
                .param("revisionId", revisionId)
                .param("seedIds", arrayLiteral(seedIds))
                .param("relations", arrayLiteral(limits.relations()))
                .param("provenances", arrayLiteral(limits.provenances()))
                .param("overrides", limits.relations().contains(EdgeRelation.OVERRIDES))
                .param("maxDepth", limits.maxDepth())
                .param("maxFanOut", limits.maxFanOut())
                .param("maxRows", limits.maxRows())
                .query((rs, row) -> new WalkRow(
                        rs.getLong("symbol_id"),
                        rs.getLong("seed_id"),
                        rs.getLong("parent_id"),
                        rs.getInt("depth"),
                        rs.getBoolean("overflow"),
                        longs(rs.getArray("edge_path")),
                        rs.getLong("walked")))
                .list();
    }

    /** The revision's edges among {@code ids}; IDs of other revisions are ignored. */
    public Map<Long, EdgeRow> edges(long revisionId, Collection<Long> ids) {
        Map<Long, EdgeRow> edges = new HashMap<>();
        if (ids.isEmpty()) {
            return edges;
        }
        jdbc.sql(EDGES)
                .param("revisionId", revisionId)
                .param("ids", arrayLiteral(ids))
                .query(rs -> {
                    long id = rs.getLong("id");
                    edges.put(
                            id,
                            new EdgeRow(
                                    id,
                                    rs.getLong("source_symbol_id"),
                                    rs.getLong("target_symbol_id"),
                                    EdgeRelation.valueOf(rs.getString("relation")),
                                    EdgeProvenance.valueOf(rs.getString("provenance")),
                                    rs.getInt("line")));
                });
        return edges;
    }

    /** The revision's symbols among {@code ids}, by internal ID; IDs outside the revision are ignored. */
    public Map<Long, SymbolSummary> symbols(long revisionId, Collection<Long> ids) {
        Map<Long, SymbolSummary> symbols = new HashMap<>();
        if (ids.isEmpty()) {
            return symbols;
        }
        jdbc.sql(SYMBOLS)
                .param("revisionId", revisionId)
                .param("ids", arrayLiteral(ids))
                .query(rs -> {
                    symbols.put(rs.getLong("id"), RevisionQueries.toSummary(rs, rs.getString("path")));
                });
        return symbols;
    }

    /**
     * The walk, with {@code from} the edge column that matches the current symbol and {@code to} the one that gives
     * the next. Postgres runs the recursion one depth at a time and stops pulling rows at the {@code walked} limit, so
     * the row limit cuts the deepest rows first. Per symbol, the {@code LATERAL} keeps one edge per distinct neighbor
     * (the lowest ID), then the first {@code maxFanOut + 1} by edge ID: the extra row only marks the overflow and isn't
     * expanded. {@code OVERRIDES} edges are also followed against their direction, so dispatch works both ways, but
     * never two in a row: that would hop from one implementation to its siblings, which don't depend on each other.
     * (Overrides edges already point at every supertype, transitively, so no chain is lost.)
     */
    private static String walk(String from, String to) {
        return """
                WITH RECURSIVE walk (symbol_id, seed_id, parent_id, depth, relation, overflow, edge_path) AS (
                    SELECT seed, seed, NULL::bigint, 0, NULL::text, false, ARRAY[]::bigint[]
                      FROM unnest(CAST(:seedIds AS bigint[])) AS seed
                  UNION ALL
                    SELECT nxt.symbol_id, w.seed_id, w.symbol_id, w.depth + 1, nxt.relation, nxt.rank > :maxFanOut,
                           w.edge_path || nxt.edge_id
                      FROM walk w
                      CROSS JOIN LATERAL (
                          SELECT hop.symbol_id, hop.edge_id, hop.relation,
                                 row_number() OVER (ORDER BY hop.edge_id) AS rank
                            FROM (SELECT DISTINCT ON (n.symbol_id) n.symbol_id, n.edge_id, n.relation
                                    FROM (SELECT e.%2$s AS symbol_id, e.id AS edge_id, e.relation
                                            FROM symbol_edge e
                                           WHERE e.revision_id = :revisionId
                                             AND e.%1$s = w.symbol_id
                                             AND e.%2$s IS NOT NULL
                                             AND e.relation = ANY (CAST(:relations AS text[]))
                                             AND e.provenance = ANY (CAST(:provenances AS text[]))
                                          UNION ALL
                                          SELECT e.%1$s, e.id, e.relation
                                            FROM symbol_edge e
                                           WHERE :overrides
                                             AND e.revision_id = :revisionId
                                             AND e.%2$s = w.symbol_id
                                             AND e.relation = 'OVERRIDES'
                                             AND e.provenance = ANY (CAST(:provenances AS text[]))) n
                                   WHERE n.symbol_id <> w.symbol_id
                                     AND (w.relation IS DISTINCT FROM 'OVERRIDES' OR n.relation <> 'OVERRIDES')
                                   ORDER BY n.symbol_id, n.edge_id) hop
                           ORDER BY hop.edge_id
                           LIMIT :maxFanOut + 1) nxt
                     WHERE w.depth < :maxDepth AND NOT w.overflow
                ) CYCLE symbol_id SET is_cycle USING cycle_path,
                walked AS (SELECT symbol_id, seed_id, parent_id, depth, overflow, edge_path
                             FROM walk
                            WHERE NOT is_cycle AND depth > 0
                            LIMIT :maxRows + 1)
                SELECT best.symbol_id, best.seed_id, best.parent_id, best.depth, best.overflow, best.edge_path,
                       (SELECT count(*) FROM walked) AS walked
                  FROM (SELECT DISTINCT ON (overflow, CASE WHEN overflow THEN parent_id ELSE symbol_id END)
                               symbol_id, seed_id, parent_id, depth, overflow, edge_path
                          FROM walked
                         ORDER BY overflow, CASE WHEN overflow THEN parent_id ELSE symbol_id END, depth,
                                  edge_path) best
                 ORDER BY best.overflow, best.depth, best.symbol_id""".formatted(from, to);
    }

    /** A Postgres array literal of numbers or enum names, which need no quoting. */
    private static String arrayLiteral(Collection<?> values) {
        return values.stream()
                .map(value -> value instanceof Enum<?> constant ? constant.name() : String.valueOf(value))
                .collect(Collectors.joining(",", "{", "}"));
    }

    private static List<Long> longs(@Nullable Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        try {
            return List.of((Long[]) array.getArray());
        } finally {
            array.free();
        }
    }
}
