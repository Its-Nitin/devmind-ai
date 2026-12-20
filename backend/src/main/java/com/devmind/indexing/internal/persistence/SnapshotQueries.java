package com.devmind.indexing.internal.persistence;

import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.RevisionSnapshotApi.RevisionFile;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.RevisionSnapshotApi.UnresolvedEdge;
import com.devmind.indexing.SymbolKind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Whole-revision reads for comparing two revisions (M5 step 5). Every statement is scoped to one revision (DB-7). The
 * caller owns the transaction.
 */
@Repository
public class SnapshotQueries {

    private static final String FILES =
            "SELECT path, file_blob_id FROM revision_file WHERE revision_id = :revisionId ORDER BY path COLLATE \"C\"";

    /** Each symbol once, at the first path of its blob (a blob can sit at several). */
    private static final String SYMBOLS = """
            SELECT s.id, s.parent_symbol_id, f.path, s.kind, s.name, s.qualified_name, s.signature, s.symbol_key,
                   s.modifiers, s.annotations, s.is_test, s.start_line, s.end_line
              FROM (SELECT file_blob_id, min(path) AS path
                      FROM revision_file
                     WHERE revision_id = :revisionId
                     GROUP BY file_blob_id) f
              JOIN code_symbol s ON s.file_blob_id = f.file_blob_id
             ORDER BY f.path COLLATE "C", s.start_line, s.id""";

    private static final String UNRESOLVED_EDGES = """
            SELECT source_symbol_id, relation, target_ref, line
              FROM symbol_edge
             WHERE revision_id = :revisionId AND target_symbol_id IS NULL
             ORDER BY source_symbol_id, line, id""";

    private static final String EXCLUSIONS = """
            SELECT e.key, e.value::int AS count
              FROM repository_revision r
             CROSS JOIN LATERAL jsonb_each_text(r.stats -> 'excluded') e
             WHERE r.id = :revisionId AND e.value::int > 0
             ORDER BY e.key""";

    private final JdbcClient jdbc;
    private final RevisionQueries revisions;

    public SnapshotQueries(JdbcClient jdbc, RevisionQueries revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    public List<RevisionFile> files(long revisionId) {
        return jdbc.sql(FILES)
                .param("revisionId", revisionId)
                .query((rs, row) -> new RevisionFile(rs.getString("path"), rs.getLong("file_blob_id")))
                .list();
    }

    public Optional<String> content(long revisionId, String path) {
        return revisions.fileContent(revisionId, path).map(RevisionReadRows.FileContent::content);
    }

    public List<RevisionSymbol> symbols(long revisionId) {
        return jdbc.sql(SYMBOLS)
                .param("revisionId", revisionId)
                .query((rs, row) -> {
                    Long parent = rs.getObject("parent_symbol_id", Long.class);
                    return new RevisionSymbol(
                            rs.getLong("id"),
                            parent,
                            rs.getString("path"),
                            SymbolKind.valueOf(rs.getString("kind")),
                            rs.getString("name"),
                            rs.getString("qualified_name"),
                            rs.getString("signature"),
                            rs.getString("symbol_key"),
                            RevisionQueries.strings(rs.getArray("modifiers")),
                            RevisionQueries.strings(rs.getArray("annotations")),
                            rs.getBoolean("is_test"),
                            rs.getInt("start_line"),
                            rs.getInt("end_line"));
                })
                .list();
    }

    public List<UnresolvedEdge> unresolvedEdges(long revisionId) {
        return jdbc.sql(UNRESOLVED_EDGES)
                .param("revisionId", revisionId)
                .query((rs, row) -> new UnresolvedEdge(
                        rs.getLong("source_symbol_id"),
                        EdgeRelation.valueOf(rs.getString("relation")),
                        rs.getString("target_ref"),
                        rs.getInt("line")))
                .list();
    }

    public Map<String, Integer> exclusions(long revisionId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbc.sql(EXCLUSIONS).param("revisionId", revisionId).query(rs -> {
            counts.put(rs.getString("key"), rs.getInt("count"));
        });
        return counts;
    }
}
