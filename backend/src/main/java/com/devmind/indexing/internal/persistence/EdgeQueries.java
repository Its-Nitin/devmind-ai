package com.devmind.indexing.internal.persistence;

import com.devmind.indexing.internal.domain.EdgeResolver.Source;
import com.devmind.indexing.internal.domain.SymbolRef;
import com.devmind.indexing.internal.persistence.IndexingRows.NewEdge;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The statements of the edge phase (V10, M5 step 1): what the resolver reads, and the revision's edges it writes. Every
 * statement is scoped to one revision (DB-7). The caller owns the transaction (SPRING-2).
 */
@Repository
public class EdgeQueries {

    /** The revision's Java files that parsed; the others have no symbols for edges to point at. */
    private static final String JAVA_SOURCES = """
            SELECT rf.path, b.content
              FROM revision_file rf
              JOIN file_blob b ON b.id = rf.file_blob_id
             WHERE rf.revision_id = :revisionId AND b.language = 'java' AND b.parse_status = 'OK'
             ORDER BY rf.path""";

    /** A key is unique within a file; the lowest ID wins should a broken blob ever repeat one. */
    private static final String SYMBOL_IDS = """
            SELECT rf.path, s.symbol_key, min(s.id) AS id
              FROM revision_file rf
              JOIN code_symbol s ON s.file_blob_id = rf.file_blob_id
             WHERE rf.revision_id = :revisionId
             GROUP BY rf.path, s.symbol_key""";

    private static final String DELETE_EDGES = "DELETE FROM symbol_edge WHERE revision_id = :revisionId";

    private static final String INSERT_EDGE = """
            INSERT INTO symbol_edge (revision_id, source_symbol_id, target_symbol_id, target_ref, relation, provenance,
                                     line)
            VALUES (:revisionId, :sourceId, :targetId, :targetRef, :relation, :provenance, :line)""";

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batch;

    public EdgeQueries(JdbcClient jdbc, NamedParameterJdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    public List<Source> javaSources(long revisionId) {
        return jdbc.sql(JAVA_SOURCES)
                .param("revisionId", revisionId)
                .query((rs, row) -> new Source(rs.getString("path"), rs.getString("content")))
                .list();
    }

    public Map<SymbolRef, Long> symbolIds(long revisionId) {
        Map<SymbolRef, Long> ids = new HashMap<>();
        jdbc.sql(SYMBOL_IDS).param("revisionId", revisionId).query(rs -> {
            ids.put(new SymbolRef(rs.getString("path"), rs.getString("symbol_key")), rs.getLong("id"));
        });
        return ids;
    }

    /** Replaces the revision's edges with {@code edges}, in one JDBC batch (DB-8). */
    public void replaceEdges(long revisionId, List<NewEdge> edges) {
        jdbc.sql(DELETE_EDGES).param("revisionId", revisionId).update();
        if (edges.isEmpty()) {
            return;
        }
        batch.batchUpdate(
                INSERT_EDGE,
                edges.stream()
                        .map(edge -> new MapSqlParameterSource()
                                .addValue("revisionId", revisionId)
                                .addValue("sourceId", edge.sourceId())
                                .addValue("targetId", edge.targetId())
                                .addValue("targetRef", edge.targetRef())
                                .addValue("relation", edge.relation().name())
                                .addValue("provenance", edge.provenance().name())
                                .addValue("line", edge.line()))
                        .toArray(SqlParameterSource[]::new));
    }
}
