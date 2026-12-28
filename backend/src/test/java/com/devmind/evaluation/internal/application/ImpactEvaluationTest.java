package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.application.EvaluationProperties.Mode;
import com.devmind.evaluation.internal.application.EvaluationProperties.Split;
import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.domain.ImpactReviewFile;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.identity.UserDirectory;
import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisRef;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.ImpactApi;
import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.SymbolGraphApi;
import com.devmind.job.JobApi;
import com.devmind.job.JobId;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.retrieval.internal.application.RetrievalFixture;
import com.devmind.support.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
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
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * An impact evaluation run end to end (M5 step 12): dataset to reports, review file and {@code evaluation_run} row, then
 * the filled-in review file to risk-finding precision. Revisions are the retrieval fixture's two commits, indexed
 * through the normal pipeline; the analysis is a scripted {@link ImpactApi}, because the impact module's own tests
 * cover the analysis and the job worker is off in tests.
 */
@IntegrationTest
class ImpactEvaluationTest {

    private static final Instant NOW = Instant.parse("2026-12-26T10:15:30Z");

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ScriptedImpact impact = new ScriptedImpact();
    private final ImpactEvaluation evaluation;
    private final ImpactReviewSummaryRun reviewSummary;

    private RetrievalFixture fixture;
    private UUID project;
    private String owner;

    @Autowired
    ImpactEvaluationTest(
            ApplicationContext context,
            JdbcClient jdbc,
            JsonMapper json,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            IndexingApi indexing,
            JobApi jobs,
            RevisionSnapshotApi snapshots,
            SymbolGraphApi graph) {
        this.context = context;
        this.jdbc = jdbc;
        this.json = json;
        ReportFiles reports = new ReportFiles(json);
        this.evaluation = new ImpactEvaluation(
                new DatasetFile(),
                users,
                accessPolicy,
                new RevisionPreparation(indexing, jobs),
                impact,
                snapshots,
                graph,
                new DevMindCheckout(),
                reports,
                new EvaluationRunQueries(jdbc),
                json,
                Clock.fixed(NOW, ZoneOffset.UTC));
        this.reviewSummary = new ImpactReviewSummaryRun(reports);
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
    void scoresEachCaseWritesTheReportsAndRecordsTheRun() throws Exception {
        // Given: one case on the fixture's second commit; its analysis takes a poll to finish
        Path dataset = dataset(fixture.after());
        impact.pollsBeforeDone = 1;

        // When
        ImpactEvaluation.Outcome outcome = evaluation.run(settings(dataset, Mode.IMPACT, null));

        // Then: base…head was analyzed and scored
        assertThat(impact.started).containsExactly(fixture.before() + ".." + fixture.after());
        assertThat(outcome.report().header().complete()).isTrue();
        assertThat(outcome.report().header().chatModel()).isEqualTo("fake-model");
        assertThat(outcome.report().summary().tests().method().recall()).isEqualTo(0.5);
        assertThat(outcome.report().summary().changed().recall()).isEqualTo(1.0);

        // and the files carry the UTC time and config name
        assertThat(outcome.files().json().getFileName()).hasToString("20261226-101530-impact.json");
        assertThat(outcome.files().markdown()).content().contains("| Test recall (method) | 50.0% |");
        JsonNode report = json.readTree(Files.readString(outcome.files().json()));
        assertThat(report.at("/header/mode").asString()).isEqualTo("IMPACT");
        assertThat(report.at("/header/baseRevision").asString()).isEqualTo(fixture.before());
        assertThat(report.at("/cases/0/tests/method/recall").asDouble()).isEqualTo(0.5);
        assertThat(report.at("/cases/0/missedTests/0").asString()).isEqualTo("com.acme.OtherTests#b");

        // and the review file lists the findings, unanswered
        ImpactReviewFile review = new YAMLMapper()
                .readValue(
                        Files.readString(Objects.requireNonNull(outcome.files().review())), ImpactReviewFile.class);
        assertThat(review.reviews()).hasSize(2).noneMatch(ImpactReviewFile.Review::reviewed);

        // and the run is recorded (V12 allows the mode)
        Map<String, @Nullable Object> run = jdbc.sql("SELECT mode, split, config_name FROM evaluation_run WHERE id = ?")
                .param(outcome.runId())
                .query()
                .singleRow();
        assertThat(run)
                .containsEntry("mode", "IMPACT")
                .containsEntry("split", "ALL")
                .containsEntry("config_name", "impact");

        // When: the review is filled in and summarized
        Path filled = outcome.files().review();
        Files.writeString(
                filled,
                Files.readString(filled)
                        .replaceFirst("actionable: null", "actionable: true")
                        .replaceFirst("relevant: null", "relevant: true"),
                StandardCharsets.UTF_8);
        ImpactReviewSummaryRun.Outcome summary =
                reviewSummary.run(settings(dataset, Mode.IMPACT_REVIEW_SUMMARY, filled));

        // Then: one VERIFIED finding reviewed and useful, the INFERRED one not reviewed
        assertThat(java.util.Objects.requireNonNull(summary.summary().byBasis().get("VERIFIED"))
                        .precision())
                .isEqualTo(1.0);
        assertThat(java.util.Objects.requireNonNull(summary.summary().byBasis().get("INFERRED"))
                        .reviewed())
                .isZero();
        assertThat(summary.markdown().getFileName()).hasToString("20261226-101530-impact.review.md");
    }

    @Test
    void reportsACaseThatCannotBeAnalyzedAndGoesOn() throws Exception {
        // Given
        Path dataset = dataset(fixture.after());
        impact.failStart = true;

        // When
        ImpactEvaluation.Outcome outcome = evaluation.run(settings(dataset, Mode.IMPACT, null));

        // Then
        assertThat(outcome.report().header().complete()).isFalse();
        assertThat(outcome.report().cases().getFirst().status()).isEqualTo("ERROR");
        assertThat(outcome.report().cases().getFirst().error()).contains("no analysis today");
        assertThat(outcome.report().summary().completed()).isZero();
    }

    @Test
    void refusesADatasetWithAMissingFailingTestsFile() throws Exception {
        // Given
        Path dataset = dataset(fixture.after());
        Files.delete(temp.resolve("cases/01.failing.txt"));

        // When / Then: before anything is indexed or analyzed
        assertThatThrownBy(() -> evaluation.run(settings(dataset, Mode.IMPACT, null)))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining("i01: no failing-tests file cases/01.failing.txt");
        assertThat(impact.started).isEmpty();
    }

    private EvaluationProperties settings(Path dataset, Mode mode, @Nullable Path reviewFile) {
        return new EvaluationProperties(
                dataset.toString(),
                mode,
                "impact",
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

    private Path dataset(String head) throws IOException {
        Files.createDirectories(temp.resolve("cases"));
        Files.writeString(temp.resolve("cases/01.patch"), "diff\n", StandardCharsets.UTF_8);
        Files.writeString(
                temp.resolve("cases/01.failing.txt"),
                "com.acme.OtherTests#b\ncom.acme.OwnerTests#a\n",
                StandardCharsets.UTF_8);
        Path file = temp.resolve("impact.yaml");
        Files.writeString(file, """
                datasetVersion: 2
                target: fixture
                baseRevision: %s
                cases:
                  - id: i01
                    headCommit: "%s"
                    kind: condition-flip
                    patch: cases/01.patch
                    expectedChangedSymbols: ["com.acme.OwnerService#find(int)"]
                    failingTests: cases/01.failing.txt
                    notes: "fixture"
                """.formatted(fixture.before(), head), StandardCharsets.UTF_8);
        return file;
    }

    /** Analyses that finish after {@link #pollsBeforeDone} status checks, with a canned report. */
    static final class ScriptedImpact implements ImpactApi {

        final List<String> started = new ArrayList<>();
        final AnalysisId id = new AnalysisId(UUID.randomUUID());
        int pollsBeforeDone;
        boolean failStart;
        private String head = "";
        private String base = "";

        @Override
        public AnalysisRef startAnalysis(long projectId, String baseRef, String headRef) {
            if (failStart) {
                throw new IllegalStateException("no analysis today");
            }
            started.add(baseRef + ".." + headRef);
            base = baseRef;
            head = headRef;
            return new AnalysisRef(id, new JobId(UUID.randomUUID()), AnalysisStatus.QUEUED);
        }

        @Override
        public AnalysisStatus status(long projectId, AnalysisId analysis) {
            return pollsBeforeDone-- > 0 ? AnalysisStatus.RUNNING : AnalysisStatus.SUCCEEDED;
        }

        @Override
        public AnalysisReportView report(long projectId, AnalysisId analysis) {
            return new AnalysisReportView(
                    AnalysisStatus.SUCCEEDED,
                    base,
                    head,
                    800L,
                    List.of(new AnalysisReportView.ChangedSymbol(
                            "com.acme.OwnerService#find(int)", null, "MODIFIED", "METHOD", "HEAD", false)),
                    List.of(new AnalysisReportView.RecommendedTest(
                            "com.acme.OwnerTests#a()", "METHOD", "HIGH", List.of("REACHES"))),
                    List.of(),
                    2,
                    false,
                    List.of(
                            new AnalysisReportView.Finding(
                                    "VERIFIED", "BLAST_RADIUS", "LOW", "HIGH", "wide", "r", List.of("HEAD:A.java:1-2")),
                            new AnalysisReportView.Finding(
                                    "INFERRED", "DATA_INTEGRITY", "MEDIUM", "LOW", "maybe", "r", List.of())),
                    List.of(),
                    List.of(),
                    new AnalysisReportView.ModelRun("COMPLETED", "fake-model", 10, 5, 100L, false));
        }
    }
}
