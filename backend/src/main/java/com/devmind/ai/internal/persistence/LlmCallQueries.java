package com.devmind.ai.internal.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Writes {@code llm_call} audit rows (V7). The caller owns the transaction. Rows never hold content (AI-13). */
@Repository
public class LlmCallQueries {

    private static final String INSERT = """
            INSERT INTO llm_call (project_id, purpose, provider, model, prompt_id, prompt_version, input_tokens,
                                  output_tokens, latency_ms, outcome, correlation_id, created_at)
            VALUES (:projectId, :purpose, :provider, :model, :promptId, :promptVersion, :inputTokens,
                    :outputTokens, :latencyMs, :outcome, :correlationId, :createdAt)
            RETURNING id""";

    private final JdbcClient jdbc;

    public LlmCallQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One logical chat call.
     *
     * @param projectId the internal project ID the call is billed to, if any
     * @param purpose what the call was for
     * @param provider the adapter's provider name
     * @param model the model that answered, or the configured one
     * @param promptId the template name
     * @param promptVersion the template version
     * @param inputTokens prompt tokens over all attempts, if reported
     * @param outputTokens generated tokens over all attempts, if reported
     * @param latencyMs wall time over all attempts
     * @param outcome {@code OK}, {@code REPAIRED}, {@code INVALID_OUTPUT}, {@code TIMEOUT} or {@code ERROR}
     * @param correlationId ties the row to the request that caused it
     * @param createdAt when the call ended
     */
    public record LlmCall(
            @Nullable Long projectId,
            String purpose,
            String provider,
            String model,
            String promptId,
            int promptVersion,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            int latencyMs,
            String outcome,
            String correlationId,
            Instant createdAt) {}

    /** Inserts {@code call} and returns its ID. */
    public long insert(LlmCall call) {
        return jdbc.sql(INSERT)
                .param("projectId", call.projectId())
                .param("purpose", call.purpose())
                .param("provider", call.provider())
                .param("model", call.model())
                .param("promptId", call.promptId())
                .param("promptVersion", call.promptVersion())
                .param("inputTokens", call.inputTokens())
                .param("outputTokens", call.outputTokens())
                .param("latencyMs", call.latencyMs())
                .param("outcome", call.outcome())
                .param("correlationId", call.correlationId())
                .param("createdAt", call.createdAt().atOffset(ZoneOffset.UTC))
                .query((rs, row) -> rs.getLong(1))
                .single();
    }
}
