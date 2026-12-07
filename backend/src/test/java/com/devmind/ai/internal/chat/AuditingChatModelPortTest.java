package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.PromptRef;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.support.FakeChatModel;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The wired {@link ChatModelPort} on Testcontainers Postgres: one {@code llm_call} row per logical call with the right
 * outcome, in its own transaction, without content (AI-2, AI-13), plus metrics.
 */
@IntegrationTest
class AuditingChatModelPortTest {

    record Answer(@NotBlank String text) {}

    private static final String PROMPT_MARKER = "PROMPT_MARKER_7f3a";
    private static final String OUTPUT_MARKER = "OUTPUT_MARKER_91bc";

    private final ChatModelPort port;
    private final FakeChatModel fake;
    private final JdbcClient jdbc;
    private final MeterRegistry meters;
    private final TransactionTemplate transaction;
    private final TestProjects projects;

    @Autowired
    AuditingChatModelPortTest(
            ChatModelPort port,
            FakeChatModel fake,
            JdbcClient jdbc,
            MeterRegistry meters,
            PlatformTransactionManager transactionManager) {
        this.port = port;
        this.fake = fake;
        this.jdbc = jdbc;
        this.meters = meters;
        this.transaction = new TransactionTemplate(transactionManager);
        this.projects = new TestProjects(jdbc);
    }

    @BeforeEach
    void resetFake() {
        fake.reset();
    }

    @Test
    void writesOneRowWithUsageModelPromptAndOutcome() {
        // Given
        long projectId = projects.insertProject().id();
        fake.replies("{\"text\":\"" + OUTPUT_MARKER + "\"}");
        String correlationId = UUID.randomUUID().toString();

        // When
        StructuredResult<Answer> result = port.generate(request(projectId, correlationId));

        // Then: the answer
        assertThat(result.outcome()).isEqualTo(Outcome.OK);
        assertThat(result.value()).isEqualTo(new Answer(OUTPUT_MARKER));
        // And: its audit row
        Map<String, @Nullable Object> row = row(correlationId);
        assertThat(row)
                .containsEntry("project_id", projectId)
                .containsEntry("purpose", "qa-answer")
                .containsEntry("provider", FakeChatModel.PROVIDER)
                .containsEntry("model", FakeChatModel.MODEL)
                .containsEntry("prompt_id", "qa-answer")
                .containsEntry("prompt_version", 1)
                .containsEntry("input_tokens", 120)
                .containsEntry("output_tokens", 30)
                .containsEntry("outcome", "OK");
        assertThat((Integer) row.get("latency_ms")).isNotNegative();
        assertThat(row.get("created_at")).isNotNull();
        // And: the result links to that row
        assertThat(result.callId()).isEqualTo(row.get("id"));
    }

    @Test
    void neverStoresPromptOrOutputContent() {
        fake.replies("{\"text\":\"" + OUTPUT_MARKER + "\"}");
        String correlationId = UUID.randomUUID().toString();

        port.generate(request(null, correlationId));

        String wholeRow = jdbc.sql("SELECT row_to_json(c)::text FROM llm_call c WHERE correlation_id = ?")
                .param(correlationId)
                .query(String.class)
                .single();
        assertThat(wholeRow).doesNotContain(PROMPT_MARKER).doesNotContain(OUTPUT_MARKER);
    }

    @Test
    void auditsInvalidOutputAsOneRowWithBothCallsTokens() {
        // Given: invalid, then invalid again after the repair call
        fake.replies("not json at all", "{\"text\":\"\"}");
        String correlationId = UUID.randomUUID().toString();

        StructuredResult<Answer> result = port.generate(request(null, correlationId));

        assertThat(result.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
        assertThat(fake.requests()).hasSize(2);
        assertThat(row(correlationId))
                .containsEntry("outcome", "INVALID_OUTPUT")
                .containsEntry("input_tokens", 240)
                .containsEntry("output_tokens", 60)
                .containsEntry("project_id", null);
    }

    @Test
    void auditsARepairedCallAsOneRepairedRow() {
        fake.replies("{\"text\":\"\"}", "{\"text\":\"fixed\"}");
        String correlationId = UUID.randomUUID().toString();

        StructuredResult<Answer> result = port.generate(request(null, correlationId));

        assertThat(result.outcome()).isEqualTo(Outcome.REPAIRED);
        assertThat(result.value()).isEqualTo(new Answer("fixed"));
        assertThat(jdbc.sql("SELECT count(*) FROM llm_call WHERE correlation_id = ?")
                        .param(correlationId)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
        assertThat(row(correlationId)).containsEntry("outcome", "REPAIRED").containsEntry("input_tokens", 240);
    }

    @Test
    void auditsATimeoutAfterTheRetryWithUnknownTokens() {
        fake.timesOut().timesOut();
        String correlationId = UUID.randomUUID().toString();

        StructuredResult<Answer> result = port.generate(request(null, correlationId));

        assertThat(result.outcome()).isEqualTo(Outcome.TIMEOUT);
        assertThat(fake.requests()).hasSize(2);
        assertThat(row(correlationId))
                .containsEntry("outcome", "TIMEOUT")
                .containsEntry("input_tokens", null)
                .containsEntry("output_tokens", null);
    }

    @Test
    void auditsAnUnexpectedFailureAsErrorAndRethrows() {
        // Given: nothing scripted, so the fake throws IllegalStateException
        String correlationId = UUID.randomUUID().toString();

        // When
        Throwable thrown = catchThrowable(() -> port.generate(request(null, correlationId)));

        // Then
        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(row(correlationId)).containsEntry("outcome", "ERROR").containsEntry("model", FakeChatModel.MODEL);
    }

    @Test
    void theRowSurvivesTheCallersRollback() {
        fake.replies("{\"text\":\"x\"}");
        String correlationId = UUID.randomUUID().toString();

        transaction.executeWithoutResult(status -> {
            port.generate(request(null, correlationId));
            status.setRollbackOnly();
        });

        assertThat(row(correlationId)).containsEntry("outcome", "OK");
    }

    @Test
    void recordsMetrics() {
        fake.replies("{\"text\":\"x\"}");
        double before = outcomeCount();

        port.generate(request(null, UUID.randomUUID().toString()));

        assertThat(outcomeCount()).isEqualTo(before + 1);
        assertThat(meters.get("devmind.llm.latency")
                        .tag("purpose", "qa-answer")
                        .tag("model", FakeChatModel.MODEL)
                        .timer()
                        .count())
                .isPositive();
        assertThat(meters.get("devmind.llm.tokens")
                        .tag("direction", "input")
                        .counter()
                        .count())
                .isGreaterThanOrEqualTo(120);
    }

    private double outcomeCount() {
        Counter counter = meters.find("devmind.llm.outcome")
                .tag("purpose", "qa-answer")
                .tag("outcome", "OK")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private Map<String, @Nullable Object> row(String correlationId) {
        return jdbc.sql("""
                        SELECT id, project_id, purpose, provider, model, prompt_id, prompt_version, input_tokens,
                               output_tokens, latency_ms, outcome, created_at
                        FROM llm_call WHERE correlation_id = ?""").param(correlationId).query().singleRow();
    }

    private static StructuredRequest<Answer> request(@Nullable Long projectId, String correlationId) {
        return new StructuredRequest<>(
                "qa-answer",
                new PromptRef("qa-answer", 1),
                "system " + PROMPT_MARKER,
                "user " + PROMPT_MARKER,
                Answer.class,
                "{\"type\":\"object\"}",
                500,
                0,
                Duration.ofSeconds(30),
                projectId,
                correlationId);
    }
}
