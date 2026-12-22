package com.devmind.impact.internal.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Analyses and their stored reports (V11). The caller owns the transaction. Reads by public ID return the project, so
 * the caller can check ownership before showing anything (SEC-1).
 */
@Repository
public class AnalysisQueries {

    private static final String RUN_COLUMNS = """
            id, public_id, project_id, base_revision_id, head_revision_id, base_ref, head_ref, status, job_id,
            summary::text AS summary, created_at, finished_at""";

    private static final String INSERT_RUN = """
            INSERT INTO analysis_run (public_id, project_id, base_revision_id, head_revision_id, base_ref, head_ref,
                                      status, job_id, config, summary, created_at)
            VALUES (:publicId, :projectId, :baseRevisionId, :headRevisionId, :baseRef, :headRef, 'QUEUED', :jobId,
                    CAST(:config AS jsonb), CAST(:summary AS jsonb), :createdAt)
            ON CONFLICT (job_id) DO NOTHING""";

    private static final String FIND_BY_JOB = "SELECT " + RUN_COLUMNS + " FROM analysis_run WHERE job_id = :jobId";

    private static final String FIND_BY_PUBLIC_ID =
            "SELECT " + RUN_COLUMNS + " FROM analysis_run WHERE public_id = :publicId";

    private static final String MARK_RUNNING = """
            UPDATE analysis_run SET status = 'RUNNING' WHERE id = :id AND status IN ('QUEUED', 'RUNNING')""";

    private static final String MARK_FAILED = """
            UPDATE analysis_run SET status = 'FAILED', finished_at = :finishedAt
             WHERE id = :id AND status IN ('QUEUED', 'RUNNING')""";

    private static final String FINISH = """
            UPDATE analysis_run SET status = 'SUCCEEDED', summary = CAST(:summary AS jsonb), finished_at = :finishedAt
             WHERE id = :id""";

    private static final String DELETE_CHANGED = "DELETE FROM changed_symbol WHERE analysis_run_id = :runId";
    private static final String DELETE_IMPACTED = "DELETE FROM impacted_symbol WHERE analysis_run_id = :runId";
    private static final String DELETE_FINDINGS = "DELETE FROM risk_finding WHERE analysis_run_id = :runId";

    private static final String INSERT_CHANGED = """
            INSERT INTO changed_symbol (analysis_run_id, symbol_key, change_type, base_symbol_id, head_symbol_id,
                                        base_symbol_key, kind, path, start_line, end_line, is_test, ordinal)
            VALUES (:runId, :symbolKey, :changeType, :baseSymbolId, :headSymbolId, :baseSymbolKey, :kind, :path,
                    :startLine, :endLine, :test, :ordinal)""";

    private static final String INSERT_IMPACTED = """
            INSERT INTO impacted_symbol (analysis_run_id, side, symbol_id, symbol_key, kind, path, start_line,
                                         end_line, depth, via_path, is_test)
            VALUES (:runId, :side, :symbolId, :symbolKey, :kind, :path, :startLine, :endLine, :depth,
                    CAST(:viaPath AS jsonb), :test)""";

    private static final String INSERT_FINDING = """
            INSERT INTO risk_finding (analysis_run_id, category, severity, confidence, basis, title, rationale,
                                      evidence, recommended_tests, validation, ordinal)
            VALUES (:runId, :category, :severity, :confidence, :basis, :title, :rationale, CAST(:evidence AS jsonb),
                    CAST(:recommendedTests AS jsonb), CAST(:validation AS jsonb), :ordinal)""";

    private static final String CHANGED = """
            SELECT symbol_key, change_type, base_symbol_id, head_symbol_id, base_symbol_key, kind, path, start_line,
                   end_line, is_test, ordinal
              FROM changed_symbol WHERE analysis_run_id = :runId ORDER BY ordinal""";

    private static final String IMPACTED = """
            SELECT side, symbol_id, symbol_key, kind, path, start_line, end_line, depth, via_path::text AS via_path,
                   is_test
              FROM impacted_symbol WHERE analysis_run_id = :runId
             ORDER BY depth, path, start_line, side, symbol_id""";

    private static final String FINDINGS = """
            SELECT category, severity, confidence, basis, title, rationale, evidence::text AS evidence,
                   recommended_tests::text AS recommended_tests, validation::text AS validation, ordinal
              FROM risk_finding
             WHERE analysis_run_id = :runId
               AND (CAST(:basis AS text) IS NULL OR basis = :basis)
               AND (CAST(:severity AS text) IS NULL OR severity = :severity)
             ORDER BY ordinal""";

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batch;

    public AnalysisQueries(JdbcClient jdbc, NamedParameterJdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    /**
     * An analysis to insert, QUEUED.
     *
     * @param jobId internal ID of the job that computes it
     * @param config the analysis config as JSON
     * @param summary the initial summary as JSON
     */
    public record NewRun(
            UUID publicId,
            long projectId,
            long baseRevisionId,
            long headRevisionId,
            String baseRef,
            String headRef,
            long jobId,
            String config,
            String summary,
            Instant createdAt) {}

    /**
     * A stored analysis.
     *
     * @param jobId internal ID of its job; null once the job is deleted
     * @param summary the summary as JSON
     */
    public record RunRow(
            long id,
            UUID publicId,
            long projectId,
            long baseRevisionId,
            long headRevisionId,
            String baseRef,
            String headRef,
            String status,
            @Nullable Long jobId,
            String summary,
            Instant createdAt,
            @Nullable Instant finishedAt) {}

    /** A changed symbol: its change, and a snapshot of the symbol on its current side. */
    public record ChangedRow(
            String symbolKey,
            String changeType,
            @Nullable Long baseSymbolId,
            @Nullable Long headSymbolId,
            @Nullable String baseSymbolKey,
            String kind,
            String path,
            int startLine,
            int endLine,
            boolean test,
            int ordinal) {}

    /**
     * An impacted symbol, as reached in one revision.
     *
     * @param viaPath its path from the change, as JSON
     */
    public record ImpactedRow(
            String side,
            long symbolId,
            String symbolKey,
            String kind,
            String path,
            int startLine,
            int endLine,
            int depth,
            String viaPath,
            boolean test) {}

    /**
     * A finding.
     *
     * @param evidence its evidence as JSON
     * @param recommendedTests its checks as JSON
     * @param validation how it was validated, as JSON
     */
    public record FindingRow(
            String category,
            String severity,
            String confidence,
            String basis,
            String title,
            String rationale,
            String evidence,
            String recommendedTests,
            String validation,
            int ordinal) {}

    /** Inserts the analysis unless its job already has one; either way, returns the job's analysis. */
    public RunRow insertIfAbsent(NewRun run) {
        jdbc.sql(INSERT_RUN)
                .param("publicId", run.publicId())
                .param("projectId", run.projectId())
                .param("baseRevisionId", run.baseRevisionId())
                .param("headRevisionId", run.headRevisionId())
                .param("baseRef", run.baseRef())
                .param("headRef", run.headRef())
                .param("jobId", run.jobId())
                .param("config", run.config())
                .param("summary", run.summary())
                .param("createdAt", utc(run.createdAt()))
                .update();
        return findByJob(run.jobId())
                .orElseThrow(() -> new IllegalStateException("analysis missing right after insert-if-absent"));
    }

    /** The analysis its job computes. */
    public Optional<RunRow> findByJob(long jobId) {
        return jdbc.sql(FIND_BY_JOB)
                .param("jobId", jobId)
                .query(AnalysisQueries::run)
                .optional();
    }

    /** An analysis of any project; the caller checks the project (SEC-1). */
    public Optional<RunRow> findByPublicId(UUID publicId) {
        return jdbc.sql(FIND_BY_PUBLIC_ID)
                .param("publicId", publicId)
                .query(AnalysisQueries::run)
                .optional();
    }

    /** Marks a queued (or retried) analysis RUNNING. */
    public void markRunning(long id) {
        jdbc.sql(MARK_RUNNING).param("id", id).update();
    }

    /** Marks an unfinished analysis FAILED. */
    public void markFailed(long id, Instant finishedAt) {
        jdbc.sql(MARK_FAILED)
                .param("id", id)
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    /**
     * Replaces the analysis's report and marks it SUCCEEDED. A retried job rewrites the same rows, so this is
     * idempotent (ADR-0009). Rows go in JDBC batches (DB-8).
     */
    public void storeReport(
            long runId,
            String summary,
            List<ChangedRow> changed,
            List<ImpactedRow> impacted,
            List<FindingRow> findings,
            Instant finishedAt) {
        jdbc.sql(DELETE_CHANGED).param("runId", runId).update();
        jdbc.sql(DELETE_IMPACTED).param("runId", runId).update();
        jdbc.sql(DELETE_FINDINGS).param("runId", runId).update();
        insertAll(
                INSERT_CHANGED,
                changed.stream()
                        .map(row -> new MapSqlParameterSource()
                                .addValue("runId", runId)
                                .addValue("symbolKey", row.symbolKey())
                                .addValue("changeType", row.changeType())
                                .addValue("baseSymbolId", row.baseSymbolId())
                                .addValue("headSymbolId", row.headSymbolId())
                                .addValue("baseSymbolKey", row.baseSymbolKey())
                                .addValue("kind", row.kind())
                                .addValue("path", row.path())
                                .addValue("startLine", row.startLine())
                                .addValue("endLine", row.endLine())
                                .addValue("test", row.test())
                                .addValue("ordinal", row.ordinal()))
                        .toList());
        insertAll(
                INSERT_IMPACTED,
                impacted.stream()
                        .map(row -> new MapSqlParameterSource()
                                .addValue("runId", runId)
                                .addValue("side", row.side())
                                .addValue("symbolId", row.symbolId())
                                .addValue("symbolKey", row.symbolKey())
                                .addValue("kind", row.kind())
                                .addValue("path", row.path())
                                .addValue("startLine", row.startLine())
                                .addValue("endLine", row.endLine())
                                .addValue("depth", row.depth())
                                .addValue("viaPath", row.viaPath())
                                .addValue("test", row.test()))
                        .toList());
        insertAll(
                INSERT_FINDING,
                findings.stream()
                        .map(row -> new MapSqlParameterSource()
                                .addValue("runId", runId)
                                .addValue("category", row.category())
                                .addValue("severity", row.severity())
                                .addValue("confidence", row.confidence())
                                .addValue("basis", row.basis())
                                .addValue("title", row.title())
                                .addValue("rationale", row.rationale())
                                .addValue("evidence", row.evidence())
                                .addValue("recommendedTests", row.recommendedTests())
                                .addValue("validation", row.validation())
                                .addValue("ordinal", row.ordinal()))
                        .toList());
        jdbc.sql(FINISH)
                .param("id", runId)
                .param("summary", summary)
                .param("finishedAt", utc(finishedAt))
                .update();
    }

    /** The analysis's changed symbols, in report order. */
    public List<ChangedRow> changed(long runId) {
        return jdbc.sql(CHANGED)
                .param("runId", runId)
                .query((rs, row) -> new ChangedRow(
                        rs.getString("symbol_key"),
                        rs.getString("change_type"),
                        rs.getObject("base_symbol_id", Long.class),
                        rs.getObject("head_symbol_id", Long.class),
                        rs.getString("base_symbol_key"),
                        rs.getString("kind"),
                        rs.getString("path"),
                        rs.getInt("start_line"),
                        rs.getInt("end_line"),
                        rs.getBoolean("is_test"),
                        rs.getInt("ordinal")))
                .list();
    }

    /** The analysis's impacted symbols, nearest first. */
    public List<ImpactedRow> impacted(long runId) {
        return jdbc.sql(IMPACTED)
                .param("runId", runId)
                .query((rs, row) -> new ImpactedRow(
                        rs.getString("side"),
                        rs.getLong("symbol_id"),
                        rs.getString("symbol_key"),
                        rs.getString("kind"),
                        rs.getString("path"),
                        rs.getInt("start_line"),
                        rs.getInt("end_line"),
                        rs.getInt("depth"),
                        rs.getString("via_path"),
                        rs.getBoolean("is_test")))
                .list();
    }

    /**
     * The analysis's findings, in report order.
     *
     * @param basis {@code VERIFIED} or {@code INFERRED}; null for both
     * @param severity {@code LOW}, {@code MEDIUM} or {@code HIGH}; null for all
     */
    public List<FindingRow> findings(long runId, @Nullable String basis, @Nullable String severity) {
        return jdbc.sql(FINDINGS)
                .param("runId", runId)
                .param("basis", basis)
                .param("severity", severity)
                .query((rs, row) -> new FindingRow(
                        rs.getString("category"),
                        rs.getString("severity"),
                        rs.getString("confidence"),
                        rs.getString("basis"),
                        rs.getString("title"),
                        rs.getString("rationale"),
                        rs.getString("evidence"),
                        rs.getString("recommended_tests"),
                        rs.getString("validation"),
                        rs.getInt("ordinal")))
                .list();
    }

    private void insertAll(String sql, List<MapSqlParameterSource> rows) {
        if (!rows.isEmpty()) {
            batch.batchUpdate(sql, rows.toArray(SqlParameterSource[]::new));
        }
    }

    private static RunRow run(ResultSet rs, int row) throws SQLException {
        return new RunRow(
                rs.getLong("id"),
                rs.getObject("public_id", UUID.class),
                rs.getLong("project_id"),
                rs.getLong("base_revision_id"),
                rs.getLong("head_revision_id"),
                rs.getString("base_ref"),
                rs.getString("head_ref"),
                rs.getString("status"),
                rs.getObject("job_id", Long.class),
                rs.getString("summary"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                instantOrNull(rs.getObject("finished_at", OffsetDateTime.class)));
    }

    private static @Nullable Instant instantOrNull(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
