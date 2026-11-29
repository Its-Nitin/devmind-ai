package com.devmind.evaluation.internal.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Writes {@code evaluation_run} rows (V6). The caller owns the transaction. */
@Profile("eval")
@Repository
public class EvaluationRunQueries {

    private static final String INSERT = """
            INSERT INTO evaluation_run (project_id, dataset, dataset_hash, mode, config_name, split, config, metrics,
                                        report_path, created_at)
            VALUES (:projectId, :dataset, :datasetHash, :mode, :configName, :split, CAST(:config AS jsonb),
                    CAST(:metrics AS jsonb), :reportPath, :createdAt)
            RETURNING id""";

    private final JdbcClient jdbc;

    public EvaluationRunQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One run.
     *
     * @param config the retrieval config, as JSON
     * @param metrics the report summary, as JSON
     */
    public record EvaluationRun(
            long projectId,
            String dataset,
            String datasetHash,
            String mode,
            String configName,
            String split,
            String config,
            String metrics,
            String reportPath,
            Instant createdAt) {}

    /** Inserts {@code run} and returns its ID. */
    public long insert(EvaluationRun run) {
        return jdbc.sql(INSERT)
                .param("projectId", run.projectId())
                .param("dataset", run.dataset())
                .param("datasetHash", run.datasetHash())
                .param("mode", run.mode())
                .param("configName", run.configName())
                .param("split", run.split())
                .param("config", run.config())
                .param("metrics", run.metrics())
                .param("reportPath", run.reportPath())
                .param("createdAt", run.createdAt().atOffset(ZoneOffset.UTC))
                .query((rs, row) -> rs.getLong(1))
                .single();
    }
}
