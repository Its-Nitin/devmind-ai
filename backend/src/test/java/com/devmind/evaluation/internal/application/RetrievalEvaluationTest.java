package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.application.EvaluationProperties.Mode;
import com.devmind.evaluation.internal.application.EvaluationProperties.Split;
import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.identity.UserDirectory;
import com.devmind.indexing.IndexingApi;
import com.devmind.job.JobApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.internal.application.RetrievalFixture;
import com.devmind.support.FakeEmbedding;
import com.devmind.support.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A retrieval evaluation run end to end (M3 step 5), on the retrieval fixture with the fake embedding: dataset to
 * reports and the {@code evaluation_run} row. The beans are built by hand because they only exist in the {@code eval}
 * profile, and a context in that profile would run the runner and exit.
 */
@IntegrationTest
class RetrievalEvaluationTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:15:30Z");

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final RetrievalEvaluation evaluation;

    private RetrievalFixture fixture;
    private UUID project;
    private String owner;

    @Autowired
    RetrievalEvaluationTest(
            ApplicationContext context,
            JdbcClient jdbc,
            JsonMapper json,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            IndexingApi indexing,
            JobApi jobs,
            RetrievalApi retrieval) {
        this.context = context;
        this.jdbc = jdbc;
        this.json = json;
        this.evaluation = new RetrievalEvaluation(
                new RunPreparation(
                        new DatasetFile(), users, accessPolicy, new RevisionPreparation(indexing, jobs), indexing),
                retrieval,
                new DevMindCheckout(),
                new ReportFiles(json),
                new EvaluationRunQueries(jdbc),
                json,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @BeforeEach
    void indexFixture() {
        fixture = RetrievalFixture.index(context, jdbc, temp.resolve("repo"));
        Map<String, @Nullable Object> row =
                jdbc.sql("""
                        SELECT p.public_id, u.email FROM project p JOIN app_user u ON u.public_id = p.owner_id
                         WHERE p.id = ?""").param(fixture.projectId()).query().singleRow();
        project = (UUID) Objects.requireNonNull(row.get("public_id"));
        owner = String.valueOf(row.get("email"));
    }

    @AfterEach
    void closeFixture() {
        fixture.close();
    }

    @Test
    void writesBothReportsWithAFullHeaderAndRecordsTheRun() throws Exception {
        // Given
        Path dataset = dataset(datasetYaml("src/main/java/com/acme/OwnerService.java"));

        // When
        RetrievalEvaluation.Outcome outcome = evaluation.run(settings(dataset, "hybrid", Split.ALL));

        // Then: the file names carry the UTC time and config name
        assertThat(outcome.files().json().getFileName()).hasToString("20261129-101530-hybrid.json");
        assertThat(outcome.files().markdown().getFileName()).hasToString("20261129-101530-hybrid.md");
        JsonNode report = json.readTree(Files.readString(outcome.files().json()));
        JsonNode header = report.at("/header");
        assertThat(header.at("/devmindCommit").asString()).isEqualTo(DevMindCheckout.UNKNOWN);
        assertThat(header.at("/devmindDirty").asBoolean()).isTrue();
        assertThat(header.at("/createdAt").asString()).isEqualTo("2026-11-29T10:15:30Z");
        assertThat(header.at("/mode").asString()).isEqualTo("RETRIEVAL");
        assertThat(header.at("/configName").asString()).isEqualTo("hybrid");
        assertThat(header.at("/dataset").asString()).endsWith("dataset.yaml");
        assertThat(header.at("/datasetVersion").asInt()).isEqualTo(3);
        assertThat(header.at("/datasetSha256").asString())
                .isEqualTo(java.util.HexFormat.of()
                        .formatHex(java.security.MessageDigest.getInstance("SHA-256")
                                .digest(Files.readAllBytes(dataset))));
        assertThat(header.at("/split").asString()).isEqualTo("ALL");
        assertThat(header.at("/target").asString()).isEqualTo("fixture");
        assertThat(header.at("/revisions/0/commitSha").asString()).isEqualTo(fixture.before());
        assertThat(header.at("/revisions/1/commitSha").asString()).isEqualTo(fixture.after());
        assertThat(header.at("/revisions/0/indexConfigHash").asString()).hasSize(64);
        assertThat(header.at("/embeddingModel/digest").asString()).isEqualTo(FakeEmbedding.MODEL.digest());
        assertThat(header.at("/retrievalConfig/retrievers").size()).isEqualTo(3);
        assertThat(header.at("/retrievalConfig/rrfK").asInt()).isEqualTo(60);
        assertThat(header.at("/complete").asBoolean()).isTrue();

        // and the metrics leave the abstention question out
        assertThat(report.at("/summary/overall/questions").asInt()).isEqualTo(3);
        assertThat(report.at("/summary/abstentionQuestions").asInt()).isEqualTo(1);
        assertThat(report.at("/questions").size()).isEqualTo(4);
        assertThat(report.at("/questions/0/id").asString()).isEqualTo("q001");
        assertThat(report.at("/questions/0/pass").asBoolean()).isTrue();
        assertThat(report.at("/questions/0/top/0/rank").asInt()).isEqualTo(1);
        assertThat(report.at("/questions/1/revision").asString()).isEqualTo(fixture.after());
        String markdown = Files.readString(outcome.files().markdown());
        assertThat(markdown)
                .startsWith("# Retrieval evaluation: hybrid (all)")
                .contains("| **overall** | 3 |", "Recall@5", fixture.before(), FakeEmbedding.MODEL.digest());

        Map<String, @Nullable Object> run = jdbc.sql("SELECT * FROM evaluation_run WHERE id = ?")
                .param(outcome.runId())
                .query()
                .singleRow();
        assertThat(run)
                .containsEntry("project_id", fixture.projectId())
                .containsEntry("config_name", "hybrid")
                .containsEntry("mode", "RETRIEVAL")
                .containsEntry("split", "ALL")
                .containsEntry("dataset_hash", header.at("/datasetSha256").asString());
        assertThat(String.valueOf(run.get("report_path"))).endsWith("20261129-101530-hybrid.json");
        assertThat(String.valueOf(run.get("config"))).contains("\"rrfK\"");
        assertThat(String.valueOf(run.get("metrics"))).contains("\"recallAt5\"");
    }

    @Test
    void runsOnlyTheRequestedSplit() throws IOException {
        // When
        RetrievalEvaluation.Outcome outcome = evaluation.run(
                settings(dataset(datasetYaml("src/main/java/com/acme/OwnerService.java")), "dev-only", Split.DEV));

        // Then: q002 is the holdout question
        assertThat(outcome.report().questions())
                .extracting(question -> question.id())
                .containsExactly("q001", "q003", "q004");
        assertThat(outcome.report().header().revisions()).hasSize(1);
    }

    @Test
    void refusesADatasetThatExpectsAFileTheRevisionLacks() throws IOException {
        // Given
        Path dataset = dataset(datasetYaml("src/main/java/com/acme/Missing.java"));

        // When / Then
        assertThatThrownBy(() -> evaluation.run(settings(dataset, "broken", Split.ALL)))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining(
                        "q001: src/main/java/com/acme/Missing.java isn't in revision " + fixture.before());
        assertThat(temp.resolve("reports")).doesNotExist();
    }

    @Test
    void refusesAnInvalidDatasetBeforeRetrievingAnything() throws IOException {
        // Given
        Path dataset =
                dataset(datasetYaml("src/main/java/com/acme/OwnerService.java").replace("explanation", "musings"));

        // When / Then
        assertThatThrownBy(() -> evaluation.run(settings(dataset, "broken", Split.ALL)))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining("unknown category 'musings'");
    }

    private EvaluationProperties settings(Path dataset, String configName, Split split) {
        return new EvaluationProperties(
                dataset.toString(),
                Mode.RETRIEVAL,
                configName,
                split,
                project,
                owner,
                temp.resolve("reports").toString(),
                temp.toString(),
                Duration.ofMinutes(1),
                Duration.ofMillis(10),
                Duration.ofMinutes(1),
                new EvaluationProperties.Pricing(0, 0),
                null);
    }

    private Path dataset(String yaml) throws IOException {
        Path file = temp.resolve("dataset.yaml");
        Files.writeString(file, yaml, StandardCharsets.UTF_8);
        return file;
    }

    private String datasetYaml(String firstPath) {
        return """
                datasetVersion: 3
                target: fixture
                revision: %s
                questions:
                  - id: q001
                    category: symbol_lookup
                    split: dev
                    question: "Where is an owner found by id?"
                    expected:
                      - path: "%s"
                        symbol: "OwnerService#findOwnerById(int)"
                        lines: "11-13"
                    mustAbstain: false
                  - id: q002
                    category: explanation
                    split: holdout
                    revision: %s
                    question: "How is the invoice total computed?"
                    expected:
                      - path: "src/main/java/com/acme/BillingService.java"
                        symbol: "BillingService#computeInvoiceTotal(long, long)"
                    mustAbstain: false
                  - id: q003
                    category: abstention
                    split: dev
                    question: "Which email service sends reminders?"
                    expected: []
                    mustAbstain: true
                  - id: q004
                    category: explanation
                    split: dev
                    question: "What does the project readme say about visits?"
                    expected:
                      - path: "README.md"
                    mustAbstain: false
                    notes: "path only"
                """.formatted(fixture.before(), firstPath, fixture.after());
    }
}
