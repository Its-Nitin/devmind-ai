package com.devmind.retrieval.internal.persistence;

import com.pgvector.PGvector;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The retrieval SQL (M3 steps 3-4). Every query takes an explicit revision and reaches chunks only through its {@code
 * revision_file} rows (DB-7), as a semi-join, so a blob mapped at two paths doesn't return its chunks twice. The
 * caller owns the transaction, which the {@code SET LOCAL}-style settings below need (SPRING-2).
 */
@Repository
public class RetrievalQueries {

    /** The revision's blobs, as a semi-join. */
    private static final String IN_REVISION =
            "c.file_blob_id IN (SELECT rf.file_blob_id FROM revision_file rf WHERE rf.revision_id = :revisionId)";

    private static final String LEXICAL_AND = """
            SELECT c.id, ts_rank_cd(c.search_tsv, q.query, :normalization) AS score
              FROM code_chunk c, websearch_to_tsquery('simple', :text) AS q(query)
             WHERE""" + " " + IN_REVISION + """

               AND c.search_tsv @@ q.query
             ORDER BY score DESC, c.id
             LIMIT :limit""";

    private static final String LEXICAL_OR = """
            SELECT c.id, ts_rank_cd(c.search_tsv, q.query, :normalization) AS score
              FROM code_chunk c, to_tsquery('simple', :query) AS q(query)
             WHERE""" + " " + IN_REVISION + """

               AND c.search_tsv @@ q.query
             ORDER BY score DESC, c.id
             LIMIT :limit""";

    /**
     * Nearest neighbours among the revision's chunk vectors of one model. The CTE is materialized so the HNSW scan's
     * order (approximate under {@code relaxed_order}) is re-sorted exactly, with the chunk ID breaking ties.
     */
    private static final String VECTOR = """
            WITH nearest AS MATERIALIZED (
                SELECT c.id, e.embedding <=> q.vector AS distance
                  FROM chunk_embedding e
                  JOIN code_chunk c ON c.id = e.chunk_id,
                       (SELECT CAST(:vector AS vector) AS vector) q
                 WHERE e.embedding_model_id = :modelId
                   AND""" + " " + IN_REVISION + """

                 ORDER BY e.embedding <=> q.vector
                 LIMIT :limit)
            SELECT id, 1 - distance AS score FROM nearest ORDER BY distance, id""";

    /**
     * Chunks of symbols matching one term. Exact: the name or qualified name equals the term, the symbol key starts
     * with it, or the qualified name ends with {@code .term} ({@code OwnerService#findById}). Otherwise trigram
     * similarity of the name above pg_trgm's threshold (pg_trgm's {@code %}). No LIKE, so {@code _} in a term is
     * literal.
     */
    private static final String SYMBOL_EXACT = """
            (s.name = :term OR s.qualified_name = :term OR starts_with(s.symbol_key, :term)
             OR right(s.qualified_name, length(:term) + 1) = '.' || :term)""";

    private static final String SYMBOL = "SELECT c.id, c.start_line, s.kind, s.is_test, s.qualified_name, "
            + SYMBOL_EXACT + " AS exact, similarity(s.name, :term) AS similarity" + """

              FROM code_symbol s
              JOIN code_chunk c ON c.symbol_id = s.id
             WHERE""" + " " + IN_REVISION + " AND ("
            + SYMBOL_EXACT + " OR s.name % :term)" + """

             ORDER BY exact DESC, similarity DESC, c.id
             LIMIT :limit""";

    private static final String CHUNK_DETAILS = """
            SELECT c.id, c.symbol_id, s.symbol_key, c.start_line, c.end_line, c.header, c.content,
                   (SELECT min(rf.path) FROM revision_file rf
                     WHERE rf.revision_id = :revisionId AND rf.file_blob_id = c.file_blob_id) AS path
              FROM code_chunk c
              LEFT JOIN code_symbol s ON s.id = c.symbol_id
             WHERE c.id IN (:ids) AND""" + " " + IN_REVISION;

    /** Each symbol's first chunk by line (graph expansion, M5 step 4); a long method has several. */
    private static final String FIRST_CHUNKS_OF_SYMBOLS = """
            SELECT DISTINCT ON (c.symbol_id) c.id, c.symbol_id, s.symbol_key, c.start_line, c.end_line, c.header,
                   c.content,
                   (SELECT min(rf.path) FROM revision_file rf
                     WHERE rf.revision_id = :revisionId AND rf.file_blob_id = c.file_blob_id) AS path
              FROM code_chunk c
              JOIN code_symbol s ON s.id = c.symbol_id
             WHERE c.symbol_id IN (:symbolIds) AND""" + " " + IN_REVISION + """

             ORDER BY c.symbol_id, c.start_line, c.id""";

    private static final String FILE_CONTENTS = """
            SELECT rf.path, b.content
              FROM revision_file rf
              JOIN file_blob b ON b.id = rf.file_blob_id
             WHERE rf.revision_id = :revisionId AND rf.path IN (:paths)""";

    private static final String SET_LOCAL = "SELECT set_config(:name, :value, true)";

    private static final Pattern TS_OPERAND = Pattern.compile("[a-z0-9]+");

    private final JdbcClient jdbc;

    public RetrievalQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One chunk of a ranked list, with the retriever's own score. */
    public record ScoredChunk(long chunkId, double score) {}

    /**
     * A chunk of a symbol that matched a term.
     *
     * @param kind the symbol's {@code code_symbol.kind}
     * @param exact whether the match was exact rather than by trigram similarity
     */
    public record SymbolMatch(
            long chunkId,
            int startLine,
            String kind,
            boolean test,
            String qualifiedName,
            boolean exact,
            double similarity) {}

    /** A chunk with what packing and reports need; {@code path} is the first of the blob's paths in the revision. */
    public record ChunkRow(
            long chunkId,
            String path,
            @Nullable Long symbolId,
            @Nullable String symbolKey,
            int startLine,
            int endLine,
            String header,
            String content) {}

    /** Limits every statement of the current transaction to {@code timeout} (ERR-6). */
    public void useStatementTimeout(Duration timeout) {
        setLocal("statement_timeout", Long.toString(Math.max(1, timeout.toMillis())));
    }

    /** Sets pg_trgm's similarity threshold for the current transaction. */
    public void useSimilarityThreshold(double threshold) {
        setLocal("pg_trgm.similarity_threshold", Double.toString(threshold));
    }

    /** Sets pgvector's HNSW search settings for the current transaction. */
    public void useHnswSearch(int efSearch, String iterativeScan) {
        setLocal("hnsw.ef_search", Integer.toString(efSearch));
        setLocal("hnsw.iterative_scan", iterativeScan);
    }

    /**
     * {@code websearch_to_tsquery}: chunks containing every word of {@code text}, best {@code ts_rank_cd} first.
     *
     * @param normalization {@code ts_rank_cd}'s normalization bit mask, 0 to 63 (0: none; 1: divide by 1 + log length)
     */
    public List<ScoredChunk> lexicalAll(long revisionId, String text, int normalization, int limit) {
        return jdbc.sql(LEXICAL_AND)
                .param("revisionId", revisionId)
                .param("text", text)
                .param("normalization", normalization)
                .param("limit", limit)
                .query((rs, row) -> new ScoredChunk(rs.getLong("id"), rs.getDouble("score")))
                .list();
    }

    /**
     * Chunks containing any of {@code terms}, best {@code ts_rank_cd} first.
     *
     * @param terms lowercase letters and digits only, so they're safe as {@code to_tsquery} operands; not empty
     * @param normalization as for {@link #lexicalAll}
     */
    public List<ScoredChunk> lexicalAny(long revisionId, List<String> terms, int normalization, int limit) {
        for (String term : terms) {
            if (!TS_OPERAND.matcher(term).matches()) {
                throw new IllegalArgumentException("terms must be lowercase letters and digits");
            }
        }
        if (terms.isEmpty()) {
            throw new IllegalArgumentException("at least one term is needed");
        }
        return jdbc.sql(LEXICAL_OR)
                .param("revisionId", revisionId)
                .param("query", String.join(" | ", terms))
                .param("normalization", normalization)
                .param("limit", limit)
                .query((rs, row) -> new ScoredChunk(rs.getLong("id"), rs.getDouble("score")))
                .list();
    }

    /** The chunks nearest to {@code vector} by cosine distance; the score is the cosine similarity. */
    public List<ScoredChunk> nearest(long revisionId, long modelId, float[] vector, int limit) {
        return jdbc.sql(VECTOR)
                .param("revisionId", revisionId)
                .param("modelId", modelId)
                .param("vector", new PGvector(vector))
                .param("limit", limit)
                .query((rs, row) -> new ScoredChunk(rs.getLong("id"), rs.getDouble("score")))
                .list();
    }

    /** Chunks of the revision's symbols that match {@code term}, exact matches first. */
    public List<SymbolMatch> symbolMatches(long revisionId, String term, int limit) {
        return jdbc.sql(SYMBOL)
                .param("revisionId", revisionId)
                .param("term", term)
                .param("limit", limit)
                .query((rs, row) -> new SymbolMatch(
                        rs.getLong("id"),
                        rs.getInt("start_line"),
                        rs.getString("kind"),
                        rs.getBoolean("is_test"),
                        rs.getString("qualified_name"),
                        rs.getBoolean("exact"),
                        rs.getDouble("similarity")))
                .list();
    }

    /** The chunks of {@code chunkIds} that are in the revision, by ID. */
    public Map<Long, ChunkRow> chunks(long revisionId, Collection<Long> chunkIds) {
        if (chunkIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(CHUNK_DETAILS)
                .param("revisionId", revisionId)
                .param("ids", List.copyOf(chunkIds))
                .query((rs, row) -> chunkRow(rs))
                .list()
                .stream()
                .collect(Collectors.toMap(ChunkRow::chunkId, chunk -> chunk));
    }

    /** The first chunk of each of {@code symbolIds} in the revision, by symbol ID; symbols without one are absent. */
    public Map<Long, ChunkRow> firstChunksOfSymbols(long revisionId, Collection<Long> symbolIds) {
        if (symbolIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(FIRST_CHUNKS_OF_SYMBOLS)
                .param("revisionId", revisionId)
                .param("symbolIds", List.copyOf(symbolIds))
                .query((rs, row) -> chunkRow(rs))
                .list()
                .stream()
                .collect(Collectors.toMap(chunk -> Objects.requireNonNull(chunk.symbolId()), chunk -> chunk));
    }

    private static ChunkRow chunkRow(ResultSet rs) throws SQLException {
        return new ChunkRow(
                rs.getLong("id"),
                rs.getString("path"),
                rs.getObject("symbol_id", Long.class),
                rs.getString("symbol_key"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getString("header"),
                rs.getString("content"));
    }

    /** The content of the revision's files at {@code paths}, by path. */
    public Map<String, String> fileContents(long revisionId, Collection<String> paths) {
        if (paths.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(FILE_CONTENTS)
                .param("revisionId", revisionId)
                .param("paths", List.copyOf(paths))
                .query((rs, row) -> Map.entry(rs.getString("path"), rs.getString("content")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private void setLocal(String name, String value) {
        jdbc.sql(SET_LOCAL)
                .param("name", name)
                .param("value", value)
                .query((rs, row) -> rs.getString(1))
                .single();
    }
}
