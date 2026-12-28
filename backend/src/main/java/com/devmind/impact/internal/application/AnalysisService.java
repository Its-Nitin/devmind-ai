package com.devmind.impact.internal.application;

import com.devmind.identity.UserId;
import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisRef;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.ImpactApi;
import com.devmind.impact.internal.domain.AnalysisNotFoundException;
import com.devmind.impact.internal.domain.Basis;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.RecommendedTest;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Severity;
import com.devmind.impact.internal.domain.TestReason;
import com.devmind.impact.internal.persistence.AnalysisQueries;
import com.devmind.impact.internal.persistence.AnalysisQueries.NewRun;
import com.devmind.impact.internal.persistence.AnalysisQueries.RunRow;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.job.JobApi;
import com.devmind.job.JobRef;
import com.devmind.job.JobType;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.shared.NotFoundException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts analyses and reads their reports (M5 step 9). Resolving the revisions runs outside any transaction, since it
 * may ask the embedding model server which model it serves (SPRING-2); the job and its analysis row are then written in
 * one, so the worker never claims a job whose analysis isn't there yet.
 */
@Service
public class AnalysisService implements ImpactApi {

    private final ProjectAccessPolicy accessPolicy;
    private final IndexingApi indexing;
    private final JobApi jobs;
    private final AnalysisQueries queries;
    private final AnalysisStore store;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;
    private final ImpactProperties properties;

    AnalysisService(
            ProjectAccessPolicy accessPolicy,
            IndexingApi indexing,
            JobApi jobs,
            AnalysisQueries queries,
            AnalysisStore store,
            PlatformTransactionManager transactionManager,
            JsonMapper json,
            Clock clock,
            ImpactProperties properties) {
        this.accessPolicy = accessPolicy;
        this.indexing = indexing;
        this.jobs = jobs;
        this.queries = queries;
        this.store = store;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
        this.properties = properties;
    }

    /**
     * Starts an analysis of a project {@code user} owns; see {@link #startAnalysis}.
     *
     * @throws NotFoundException ({@code project-not-found}) if {@code user} doesn't own the project, checked first
     *     (SEC-1, API-8)
     */
    public AnalysisRef submit(UserId user, ProjectId project, String baseRef, String headRef) {
        return startAnalysis(accessPolicy.requireOwner(user, project), baseRef, headRef);
    }

    @Override
    public AnalysisRef startAnalysis(long projectId, String baseRef, String headRef) {
        IndexedRevision base = indexing.readyRevision(projectId, baseRef);
        IndexedRevision head = indexing.readyRevision(projectId, headRef);
        AnalysisConfig config = AnalysisConfig.of(properties, json);
        Map<String, Object> payload = new AnalysisRequest(base.commitSha(), head.commitSha()).toPayload();
        String summary = json.writeValueAsString(AnalysisSummary.submitted(base.commitSha(), head.commitSha()));
        return Objects.requireNonNull(transaction.execute(status -> {
            JobRef job = jobs.submit(
                    projectId,
                    JobType.ANALYSIS,
                    base.revisionId() + ":" + head.revisionId() + ":" + config.hash(),
                    payload);
            RunRow run = queries.insertIfAbsent(new NewRun(
                    UUID.randomUUID(),
                    projectId,
                    base.revisionId(),
                    head.revisionId(),
                    baseRef,
                    headRef,
                    job.internalId(),
                    config.json(),
                    summary,
                    clock.instant()));
            return new AnalysisRef(new AnalysisId(run.publicId()), job.id(), AnalysisStatus.valueOf(run.status()));
        }));
    }

    @Override
    public AnalysisStatus status(long projectId, AnalysisId id) {
        RunRow run = queries.findByPublicId(id.value())
                .filter(found -> found.projectId() == projectId)
                .orElseThrow(AnalysisNotFoundException::new);
        return AnalysisStatus.valueOf(run.status());
    }

    @Override
    public AnalysisReportView report(long projectId, AnalysisId id) {
        RunRow run = queries.findByPublicId(id.value())
                .filter(found -> found.projectId() == projectId)
                .orElseThrow(AnalysisNotFoundException::new);
        AnalysisReport report = store.report(run);
        RiskAnalysis risk = store.summary(run).risk();
        return new AnalysisReportView(
                report.status(),
                report.baseSha(),
                report.headSha(),
                report.durationMillis(),
                report.changed().stream()
                        .map(symbol -> new AnalysisReportView.ChangedSymbol(
                                symbol.symbolKey(),
                                symbol.previousKey(),
                                symbol.changeType().name(),
                                symbol.kind().name(),
                                symbol.side().name(),
                                symbol.test()))
                        .toList(),
                report.recommendedTests().stream().map(AnalysisService::view).toList(),
                report.untested(),
                report.impactedSymbols(),
                report.impactTruncated(),
                store.findings(run.id(), null, null).stream()
                        .map(AnalysisService::view)
                        .toList(),
                report.unknowns().stream()
                        .map(unknown ->
                                new AnalysisReportView.Unknown(unknown.kind().name(), unknown.detail()))
                        .toList(),
                report.warnings(),
                risk == null
                        ? null
                        : new AnalysisReportView.ModelRun(
                                risk.status().name(),
                                risk.model(),
                                risk.inputTokens(),
                                risk.outputTokens(),
                                risk.modelMillis(),
                                risk.cached()));
    }

    private static AnalysisReportView.RecommendedTest view(RecommendedTest test) {
        return new AnalysisReportView.RecommendedTest(
                test.testSymbolKey(),
                test.granularity().name(),
                test.confidence().name(),
                test.reasons().stream().map(TestReason::kind).map(Enum::name).toList());
    }

    private static AnalysisReportView.Finding view(Finding finding) {
        return new AnalysisReportView.Finding(
                finding.basis().name(),
                finding.category().name(),
                finding.severity().name(),
                finding.confidence().name(),
                finding.title(),
                finding.rationale(),
                finding.evidence().stream()
                        .map(ref -> ref.side().name() + ":" + ref.path() + ":" + ref.startLine() + "-" + ref.endLine())
                        .toList());
    }

    /**
     * An analysis of a project {@code user} owns, with its report once it has SUCCEEDED.
     *
     * @throws NotFoundException ({@code analysis-not-found}) if there's no such analysis, or it's of someone else's
     *     project; both look the same (API-8)
     */
    public AnalysisReport report(UserId user, AnalysisId id) {
        return store.report(owned(user, id));
    }

    /**
     * The findings of an analysis of a project {@code user} owns, in report order: VERIFIED rule by rule, then
     * INFERRED by severity.
     *
     * @param basis only findings of this basis; null for both
     * @param severity only findings of this severity; null for all
     * @throws NotFoundException ({@code analysis-not-found}) as {@link #report}
     */
    public List<Finding> findings(UserId user, AnalysisId id, @Nullable Basis basis, @Nullable Severity severity) {
        return store.findings(owned(user, id).id(), basis, severity);
    }

    /**
     * The impact graph of an analysis of a project {@code user} owns, at most {@code devmind.impact.graph-max-nodes}
     * nodes.
     *
     * @throws NotFoundException ({@code analysis-not-found}) as {@link #report}
     */
    public AnalysisGraph graph(UserId user, AnalysisId id) {
        return store.graph(owned(user, id), properties.graphMaxNodes());
    }

    /** Someone else's analysis answers exactly like a missing one, so analysis IDs can't be probed (API-8). */
    @SuppressWarnings("UnusedException") // the cause only says project-not-found, which is what must not leak
    private RunRow owned(UserId user, AnalysisId id) {
        RunRow run = queries.findByPublicId(id.value()).orElseThrow(AnalysisNotFoundException::new);
        try {
            accessPolicy.requireOwner(user, run.projectId());
        } catch (NotFoundException notOwner) {
            throw new AnalysisNotFoundException();
        }
        return run;
    }
}
