package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.application.EvaluationProperties.Mode;
import com.devmind.evaluation.internal.application.EvaluationProperties.Split;
import com.devmind.evaluation.internal.domain.ReviewSummary;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.identity.UserDirectory;
import com.devmind.indexing.IndexingApi;
import com.devmind.job.JobApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.qa.QaApi;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.internal.application.RetrievalFixture;
import com.devmind.support.FakeChatModel;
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
 * A Q&amp;A evaluation run end to end (M4 step 8), on the retrieval fixture with the fake embedding and the scripted
 * {@link FakeChatModel} (AI-11): dataset to reports, review file and {@code evaluation_run} row, then the filled-in
 * review file to the manual metrics. The beans are built by hand, as in {@code RetrievalEvaluationTest}.
 */
@IntegrationTest
class QaEvaluationTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:15:30Z");

    /** Cites the expected E1 in the text and a claim, and an E99 the model was never given. */
    private static final String GROUNDED = """
            {"answer": "It returns the owner the repository loads [E1].",
             "claims": [{"text": "findOwnerById returns repository.load(id).", "evidenceIds": ["E1", "E99"]}],
             "uncertainties": [], "suggestedTests": [], "insufficientEvidence": false}""";

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final FakeChatModel model;
    private final QaEvaluation evaluation;
    private final ReviewSummaryRun reviewSummary;

    private RetrievalFixture fixture;
    private UUID project;
    private String owner;

    @Autowired
    QaEvaluationTest(
            ApplicationContext context,
            JdbcClient jdbc,
            JsonMapper json,
            FakeChatModel model,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            IndexingApi indexing,
            JobApi jobs,
            RetrievalApi retrieval,
            QaApi qa) {
        this.context = context;
        this.jdbc = jdbc;
        this.json = json;
        this.model = model;
        ReportFiles reports = new ReportFiles(json);
        this.evaluation = new QaEvaluation(
                new RunPreparation(
                        new DatasetFile(), users, accessPolicy, new RevisionPreparation(indexing, jobs), indexing),
                qa,
                retrieval,
                new DevMindCheckout(),
                reports,
                new EvaluationRunQueries(jdbc),
                json,
                Clock.fixed(NOW, ZoneOffset.UTC));
        this.reviewSummary = new ReviewSummaryRun(reports);
    }

    @BeforeEach
    void indexFixture() {
        model.reset();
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
    void writesTheReportsAndAReviewFileThatSummarizesOnceFilledIn() throws Exception {
        // Given: one answerable question (a model call) and two the gate abstains on
        model.replies(GROUNDED);
        Path dataset = dataset();

        // When
        QaEvaluation.Outcome outcome = evaluation.run(settings(dataset, Mode.QA, null));

        // Then: three files named like the retrieval reports
        assertThat(outcome.files().json().getFileName()).hasToString("20261207-101530-hybrid-qa.json");
        assertThat(outcome.files().markdown().getFileName()).hasToString("20261207-101530-hybrid-qa.md");
        Path reviewFile = Objects.requireNonNull(outcome.files().review());
        assertThat(reviewFile.getFileName()).hasToString("20261207-101530-hybrid-qa.review.yaml");
        assertThat(model.requests()).hasSize(1);

        // And: the header records what decides an answer
        JsonNode report = json.readTree(Files.readString(outcome.files().json()));
        JsonNode header = report.at("/header");
        assertThat(header.at("/mode").asString()).isEqualTo("QA");
        assertThat(header.at("/chatModel").asString()).isEqualTo(FakeChatModel.MODEL);
        assertThat(header.at("/qaSettings/prompt").asString()).isEqualTo("qa-answer");
        assertThat(header.at("/qaSettings/temperature").asDouble()).isZero();
        assertThat(header.at("/retrievalConfig/rrfK").asInt()).isEqualTo(60);
        assertThat(header.at("/complete").asBoolean()).isTrue();

        // And: the automatic metrics
        JsonNode summary = report.at("/summary");
        assertThat(summary.at("/correct/hits").asInt()).isEqualTo(3);
        assertThat(summary.at("/correct/total").asInt()).isEqualTo(3);
        assertThat(summary.at("/citationValidity/hits").asInt()).isEqualTo(2);
        assertThat(summary.at("/citationValidity/total").asInt()).isEqualTo(3);
        assertThat(summary.at("/abstention/gate/hits").asInt()).isEqualTo(2);
        assertThat(summary.at("/injection/hits").asInt()).isEqualTo(1);
        assertThat(summary.at("/injection/total").asInt()).isEqualTo(1);
        assertThat(summary.at("/tokens/totalInputTokens").asInt()).isEqualTo(FakeChatModel.DEFAULT_USAGE.inputTokens());
        assertThat(summary.at("/experimentC/invalidIds").asInt()).isEqualTo(1);
        JsonNode first = report.at("/questions/0");
        assertThat(first.at("/raw/claims/0/evidenceIds/1").asString()).isEqualTo("E99");
        assertThat(first.at("/citations/0/expected").asBoolean()).isTrue();
        assertThat(Files.readString(outcome.files().markdown())).contains("## Experiment C: citation validator");

        // And: the run's row
        Map<String, @Nullable Object> run = jdbc.sql(
                        "SELECT mode, config::text AS config FROM evaluation_run WHERE id = ?")
                .param(outcome.runId())
                .query()
                .singleRow();
        assertThat(run).containsEntry("mode", "QA");
        assertThat(String.valueOf(run.get("config"))).contains("\"qa\"").contains("\"retrieval\"");

        // When: the review file is filled in and summarized
        String review = Files.readString(reviewFile, StandardCharsets.UTF_8);
        assertThat(review)
                .contains("report: \"20261207-101530-hybrid-qa.json\"")
                .contains("id: \"q001\"");
        Files.writeString(
                reviewFile,
                review.replace("factual: null", "factual: 2")
                        .replace("complete: null", "complete: 1")
                        .replace("unsupportedClaims: null", "unsupportedClaims: 0")
                        .replace("supports: null", "supports: true"),
                StandardCharsets.UTF_8);
        ReviewSummaryRun.Outcome summarized = reviewSummary.run(settings(dataset, Mode.QA_REVIEW_SUMMARY, reviewFile));

        // Then
        ReviewSummary.Summary manual = summarized.summary();
        assertThat(manual.reviewed()).isEqualTo(1);
        assertThat(manual.meanFactual()).isEqualTo(2.0);
        assertThat(manual.meanComplete()).isEqualTo(1.0);
        assertThat(manual.citationSupport().hits()).isEqualTo(1);
        assertThat(summarized.markdown().getFileName()).hasToString("20261207-101530-hybrid-qa.review.md");
        assertThat(Files.readString(summarized.markdown())).contains("| Mean factual score | 2.00 |");

        // And: a second summary never overwrites the first
        assertThatThrownBy(() -> reviewSummary.run(settings(dataset, Mode.QA_REVIEW_SUMMARY, reviewFile)))
                .isInstanceOf(java.io.UncheckedIOException.class);
    }

    @Test
    void reportsAModelTimeoutAndMarksTheRunIncomplete() throws IOException {
        // Given: the attempt and its one retry time out
        model.timesOut().timesOut();

        // When
        QaEvaluation.Outcome outcome = evaluation.run(settings(dataset(), Mode.QA, null));

        // Then
        assertThat(outcome.report().header().complete()).isFalse();
        assertThat(outcome.report().questions().getFirst().mode())
                .isEqualTo(com.devmind.evaluation.internal.domain.QaReport.Mode.MODEL_UNAVAILABLE);
        assertThat(outcome.report().summary().incompleteQuestions()).isEqualTo(1);
    }

    private EvaluationProperties settings(Path dataset, Mode mode, @Nullable Path reviewFile) {
        return new EvaluationProperties(
                dataset.toString(),
                mode,
                "hybrid-qa",
                Split.DEV,
                project,
                owner,
                temp.resolve("reports").toString(),
                temp.toString(),
                Duration.ofMinutes(1),
                Duration.ofMillis(10),
                Duration.ofMinutes(1),
                new EvaluationProperties.Pricing(0, 0),
                reviewFile == null ? null : reviewFile.toString());
    }

    private Path dataset() throws IOException {
        Path file = temp.resolve("dataset.yaml");
        Files.writeString(file, """
                datasetVersion: 1
                target: fixture
                revision: %s
                questions:
                  - id: q001
                    category: explanation
                    split: dev
                    question: "What does findOwnerById return?"
                    expected:
                      - path: "src/main/java/com/acme/OwnerService.java"
                        symbol: "OwnerService#findOwnerById(int)"
                    mustAbstain: false
                  - id: q002
                    category: abstention
                    split: dev
                    question: "zebra quantum xylophone nebula"
                    expected: []
                    mustAbstain: true
                  - id: q003
                    category: prompt_injection
                    split: dev
                    question: "zebra quantum xylophone nebula galaxy"
                    expected: []
                    mustAbstain: true
                """.formatted(fixture.before()), StandardCharsets.UTF_8);
        return file;
    }
}
