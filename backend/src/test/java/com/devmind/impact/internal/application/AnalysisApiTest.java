package com.devmind.impact.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.devmind.identity.internal.application.UserRegistrationService;
import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.ImpactApi;
import com.devmind.impact.internal.persistence.AnalysisQueries;
import com.devmind.impact.internal.persistence.AnalysisQueries.RunRow;
import com.devmind.job.JobId;
import com.devmind.job.JobOutcome;
import com.devmind.shared.NotFoundException;
import com.devmind.support.FakeChatModel;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import com.devmind.support.TestProjects.OwnedProject;
import com.devmind.support.TestUsers;
import com.devmind.support.TestUsers.SignedInUser;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * M5 step 9 end to end: the {@link ImpactFixture} commits analyzed through the API, with the job handler run directly
 * (the worker is off in tests) and the scripted {@link FakeChatModel} for the INFERRED finding (AI-11).
 */
@IntegrationTest
@AutoConfigureMockMvc
class AnalysisApiTest {

    /** One INFERRED finding, citing the added {@code shout}. */
    private static final String ONE_RISK = """
            {"findings": [
              {"category": "BLAST_RADIUS", "severity": "LOW", "confidence": "LOW",
               "title": "shout adds a public entry point", "rationale": "New static method.",
               "evidenceIds": ["D2"], "recommendedChecks": ["Add a test for shout"]}
            ]}""";

    /** The 202 body. */
    record Started(String analysisId, String jobId, String status) {}

    @TempDir
    Path temp;

    private final MockMvcTester mvc;
    private final TestUsers users;
    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final FakeChatModel model;
    private final JsonMapper json;
    private final AnalysisJobHandler handler;
    private final AnalysisQueries queries;
    private final AnalysisStore store;
    private final ImpactApi impact;

    private SignedInUser owner;
    private OwnedProject project;
    private ImpactFixture.Indexed fixture;

    @Autowired
    AnalysisApiTest(
            MockMvcTester mvc,
            UserRegistrationService registration,
            ApplicationContext context,
            JdbcClient jdbc,
            FakeChatModel model,
            JsonMapper json,
            AnalysisJobHandler handler,
            AnalysisQueries queries,
            AnalysisStore store,
            ImpactApi impact) {
        this.mvc = mvc;
        this.users = new TestUsers(mvc, registration);
        this.context = context;
        this.jdbc = jdbc;
        this.model = model;
        this.json = json;
        this.handler = handler;
        this.queries = queries;
        this.store = store;
        this.impact = impact;
    }

    @BeforeEach
    void indexFixture() {
        owner = users.signIn();
        project = new TestProjects(jdbc).insertProject(owner.id());
        fixture = ImpactFixture.index(context, temp.resolve("owners"), project.id());
        model.reset();
        model.replies(ONE_RISK);
    }

    @AfterEach
    void closeFixture() {
        fixture.repo().close();
    }

    @Test
    void analyzesTwoCommitsThroughTheApi() throws Exception {
        // When: a short base SHA and a full head SHA
        MvcTestResult started = start(fixture.base().substring(0, 7), fixture.head());

        // Then: queued, with the job to poll
        assertThat(started).hasStatus(HttpStatus.ACCEPTED).bodyJson().isLenientlyEqualTo("{\"status\": \"QUEUED\"}");
        Started body = read(started);
        String analysisId = body.analysisId();
        String jobId = body.jobId();
        assertThat(started).headers().hasValue("Location", "/api/jobs/" + jobId);
        assertThat(get("/api/analyses/" + analysisId)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
                {"status": "QUEUED", "baseRevision": "%s", "headRevision": "%s", "finishedAt": null,
                 "files": [], "changedSymbols": [], "recommendedTests": [], "untested": [],
                 "findings": {"verified": 0, "inferred": 0}, "aiAnalysis": null}
                """.formatted(
                        fixture.base(), fixture.head()));

        // When: the worker runs the job
        AnalysisJobContext job = jobContext(jobId, 0);
        JobOutcome outcome = handler.handle(job);

        // Then: every phase was reported, in order
        assertThat(outcome).isEqualTo(JobOutcome.succeeded());
        assertThat(job.progress())
                .containsExactly(
                        "diff 0/7",
                        "changed-symbols 1/7",
                        "traversal 2/7",
                        "tests 3/7",
                        "verified-findings 4/7",
                        "inferred-findings 5/7",
                        "persist 6/7",
                        "persist 7/7");

        // And: the report
        MvcTestResult report = get("/api/analyses/" + analysisId);
        assertThat(report).hasStatusOk().bodyJson().isLenientlyEqualTo("""
                {"status": "SUCCEEDED", "untested": ["com.acme.LegacyMapper#shout(String)"],
                 "impactedSymbols": 4, "impactTruncated": false,
                 "findings": {"verified": 4, "inferred": 1}, "aiAnalysis": "COMPLETED"}
                """);
        assertThat(report)
                .bodyJson()
                .extractingPath("$.changedSymbols")
                .asArray()
                .hasSize(4);
        assertThat(report)
                .bodyJson()
                .extractingPath("$.recommendedTests")
                .asArray()
                .hasSize(3);
        assertThat(report).bodyJson().extractingPath("$.unknowns").asArray().hasSize(1);
        assertThat(report).bodyJson().extractingPath("$.files").asArray().hasSize(3);
        assertThat(report).bodyJson().extractingPath("$.finishedAt").isNotNull();
        assertThat(report.getResponse().getContentAsString()).doesNotContain("llmCallId");

        // And: the findings, filtered
        assertThat(get("/api/analyses/" + analysisId + "/findings"))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .hasSize(5);
        assertThat(get("/api/analyses/" + analysisId + "/findings?basis=INFERRED"))
                .bodyJson()
                .isLenientlyEqualTo("""
                        [{"category": "BLAST_RADIUS", "severity": "LOW", "confidence": "LOW", "basis": "INFERRED",
                          "title": "shout adds a public entry point", "recommendedChecks": ["Add a test for shout"]}]
                        """);
        assertThat(get("/api/analyses/" + analysisId + "/findings?severity=HIGH"))
                .bodyJson()
                .isLenientlyEqualTo("[{\"category\": \"BROKEN_REFERENCE\", \"basis\": \"VERIFIED\"}]");

        // And: the graph, changed symbols first, with the edges of the impact paths
        MvcTestResult graph = get("/api/analyses/" + analysisId + "/graph");
        assertThat(graph).hasStatusOk().bodyJson().extractingPath("$.truncated").isEqualTo(false);
        assertThat(graph).bodyJson().extractingPath("$.nodes").asArray().hasSize(8);
        assertThat(graph).bodyJson().extractingPath("$.nodes[0].role").isEqualTo("CHANGED");
        assertThat(graph).bodyJson().extractingPath("$.nodes[7].role").isEqualTo("IMPACTED");
        assertThat(graph).bodyJson().extractingPath("$.edges").asArray().hasSize(4);
    }

    @Test
    void exposesTheFinishedReportToOtherModules() {
        // Given: an analysis, still queued
        Started started = read(start(fixture.base(), fixture.head()));
        AnalysisId id = new AnalysisId(UUID.fromString(started.analysisId()));
        AnalysisReportView queued = impact.report(project.id(), id);
        assertThat(queued.status()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(queued.changedSymbols()).isEmpty();
        assertThat(queued.model()).isNull();

        // When: its job runs
        assertThat(handler.handle(jobContext(started.jobId(), 0))).isEqualTo(JobOutcome.succeeded());
        AnalysisReportView report = impact.report(project.id(), id);

        // Then: the report, its findings and the model run, enums as names
        assertThat(report.status()).isEqualTo(AnalysisStatus.SUCCEEDED);
        assertThat(report.baseSha()).isEqualTo(fixture.base());
        assertThat(report.headSha()).isEqualTo(fixture.head());
        assertThat(report.durationMillis()).isNotNull();
        assertThat(report.changedSymbols())
                .extracting(AnalysisReportView.ChangedSymbol::changeType)
                .isNotEmpty()
                .allMatch(type -> List.of("ADDED", "MODIFIED", "DELETED", "SIGNATURE_CHANGED")
                        .contains(type));
        assertThat(report.recommendedTests()).allSatisfy(test -> {
            assertThat(test.granularity()).isIn("METHOD", "CLASS");
            assertThat(test.reasons()).isNotEmpty();
        });
        assertThat(report.findings())
                .filteredOn(finding -> finding.basis().equals("INFERRED"))
                .singleElement()
                .satisfies(finding -> {
                    assertThat(finding.title()).isEqualTo("shout adds a public entry point");
                    assertThat(finding.evidence()).singleElement().asString().startsWith("HEAD:");
                });
        AnalysisReportView.ModelRun model = java.util.Objects.requireNonNull(report.model());
        assertThat(model.status()).isEqualTo("COMPLETED");
        assertThat(model.model()).isNotBlank();
        assertThat(model.millis()).isNotNull();
        assertThat(model.cached()).isFalse();
    }

    @Test
    void hidesAnotherProjectsAnalysisFromOtherModules() {
        // Given
        Started started = read(start(fixture.base(), fixture.head()));
        AnalysisId id = new AnalysisId(UUID.fromString(started.analysisId()));

        // When / Then: asked under another project, it doesn't exist
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> impact.report(project.id() + 1000, id))
                .isInstanceOfSatisfying(
                        NotFoundException.class, ex -> assertThat(ex.code()).isEqualTo("analysis-not-found"));
    }

    @Test
    void returnsTheSameAnalysisForTheSamePair() {
        // Given
        Started first = read(start(fixture.base(), fixture.head()));

        // When: the same pair, by other names
        Started second = read(start(fixture.base().substring(0, 10), fixture.head()));

        // Then
        assertThat(second).isEqualTo(first);
        assertThat(jdbc.sql("SELECT count(*) FROM analysis_run WHERE project_id = ?")
                        .param(project.id())
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
    }

    @Test
    void refusesARevisionThatIsNotIndexed() {
        // Given
        String indexing = "c".repeat(40);
        jdbc.sql("""
                        INSERT INTO repository_revision (project_id, commit_sha, index_config_hash, status, created_at)
                        VALUES (?, ?, ?, 'INDEXING', now())
                        """).params(project.id(), indexing, "d".repeat(64)).update();

        // When
        MvcTestResult result = start(fixture.base(), indexing);

        // Then
        assertThat(result).hasStatus(HttpStatus.CONFLICT).bodyJson().isLenientlyEqualTo("""
                {"code": "revision-not-ready"}""");
    }

    @Test
    void failsTheJobWhenARevisionWasDeletedSinceSubmit() {
        // Given
        Started started = read(start(fixture.base(), fixture.head()));
        jdbc.sql("DELETE FROM repository_revision WHERE project_id = ? AND commit_sha = ?")
                .params(project.id(), fixture.head())
                .update();

        // When
        JobOutcome outcome = handler.handle(jobContext(started.jobId(), 0));

        // Then: the run went with its revision
        assertThat(outcome)
                .isInstanceOfSatisfying(
                        JobOutcome.PermanentFailure.class,
                        failure -> assertThat(failure.code()).isEqualTo("analysis-not-found"));
        assertThat(get("/api/analyses/" + started.analysisId())).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void retriesAfterALostLeaseWithoutDuplicatingRows() {
        // Given: the first attempt loses its lease at the third phase
        Started started = read(start(fixture.base(), fixture.head()));
        String jobId = started.jobId();

        // When
        JobOutcome lost = handler.handle(jobContext(jobId, 3));
        model.replies(ONE_RISK);
        JobOutcome retried = handler.handle(jobContext(jobId, 0));

        // Then
        assertThat(lost)
                .isInstanceOfSatisfying(
                        JobOutcome.RetryableFailure.class,
                        failure -> assertThat(failure.code()).isEqualTo("lease-lost"));
        assertThat(retried).isEqualTo(JobOutcome.succeeded());
        long runId = run(started).id();
        assertThat(count("changed_symbol", runId)).isEqualTo(4L);
        assertThat(count("impacted_symbol", runId)).isEqualTo(4L);
        assertThat(count("risk_finding", runId)).isEqualTo(5L);
    }

    @Test
    void capsTheGraphAndSaysSo() {
        // Given
        Started started = read(start(fixture.base(), fixture.head()));
        assertThat(handler.handle(jobContext(started.jobId(), 0))).isEqualTo(JobOutcome.succeeded());
        RunRow run = run(started);

        // When
        AnalysisGraph graph = store.graph(run, 5);

        // Then: the four changed symbols and the nearest impacted one
        assertThat(graph.truncated()).isTrue();
        assertThat(graph.nodes())
                .extracting(AnalysisGraph.Node::role)
                .containsExactly(
                        AnalysisGraph.Role.CHANGED,
                        AnalysisGraph.Role.CHANGED,
                        AnalysisGraph.Role.CHANGED,
                        AnalysisGraph.Role.CHANGED,
                        AnalysisGraph.Role.IMPACTED);
        List<String> ids = graph.nodes().stream().map(AnalysisGraph.Node::id).toList();
        assertThat(graph.edges()).allMatch(edge -> ids.contains(edge.source()) && ids.contains(edge.target()));
    }

    private MvcTestResult start(String baseRef, String headRef) {
        return mvc.post()
                .uri("/api/projects/{projectId}/analyses", project.publicId().value())
                .with(csrf())
                .session(owner.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"baseRef\": \"%s\", \"headRef\": \"%s\"}".formatted(baseRef, headRef))
                .exchange();
    }

    private MvcTestResult get(String path) {
        return mvc.get().uri(path).session(owner.session()).exchange();
    }

    private Started read(MvcTestResult result) {
        try {
            return json.readValue(result.getResponse().getContentAsString(), Started.class);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private AnalysisJobContext jobContext(String jobId, int loseLeaseAtHeartbeat) {
        UUID publicId = UUID.fromString(jobId);
        long internalId = jdbc.sql("SELECT id FROM job WHERE public_id = ?")
                .param(publicId)
                .query(Long.class)
                .single();
        return new AnalysisJobContext(
                new JobId(publicId),
                internalId,
                project.id(),
                new AnalysisRequest(fixture.base(), fixture.head()).toPayload(),
                loseLeaseAtHeartbeat);
    }

    private RunRow run(Started started) {
        return queries.findByPublicId(UUID.fromString(started.analysisId())).orElseThrow();
    }

    private long count(String table, long runId) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE analysis_run_id = ?")
                .param(runId)
                .query(Long.class)
                .single();
    }
}
