package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.ChangeReport;
import com.devmind.impact.internal.persistence.AnalysisQueries;
import com.devmind.impact.internal.persistence.AnalysisQueries.RunRow;
import com.devmind.job.JobContext;
import com.devmind.job.JobHandler;
import com.devmind.job.JobOutcome;
import com.devmind.job.JobType;
import com.devmind.shared.ConflictException;
import com.devmind.shared.NotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs ANALYSIS jobs (M5 step 9): resolves both revisions again, analyzes the pair phase by phase with progress and a
 * heartbeat before each phase, then stores the report in one transaction. No transaction spans the run (SPRING-2).
 * Storing replaces the analysis's rows, so an attempt repeated after a lost lease writes the same report.
 *
 * <p>The analysis is deterministic over READY revisions, which don't change, so a failure is permanent: a revision
 * deleted or outdated since submit, or an unexpected error, which would recur. Only a lost lease is retried. A model
 * that doesn't answer isn't a failure: the report keeps its VERIFIED findings with a warning (step 8).
 */
@Component
class AnalysisJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobHandler.class);

    private final AnalysisQueries queries;
    private final ChangeAnalyzer analyzer;
    private final AnalysisStore store;
    private final Clock clock;

    AnalysisJobHandler(AnalysisQueries queries, ChangeAnalyzer analyzer, AnalysisStore store, Clock clock) {
        this.queries = queries;
        this.analyzer = analyzer;
        this.store = store;
        this.clock = clock;
    }

    @Override
    public JobType type() {
        return JobType.ANALYSIS;
    }

    @Override
    public JobOutcome handle(JobContext context) {
        Optional<AnalysisRequest> request = AnalysisRequest.fromPayload(context.payload());
        if (request.isEmpty()) {
            return JobOutcome.permanent("analysis-request-invalid", "The analysis job's payload is incomplete.");
        }
        Optional<RunRow> found = queries.findByJob(context.internalJobId());
        if (found.isEmpty()) {
            return JobOutcome.permanent(
                    "analysis-not-found",
                    "The analysis no longer exists: its project or one of its revisions was deleted.");
        }
        RunRow run = found.orElseThrow();
        queries.markRunning(run.id());
        Instant started = clock.instant();
        try {
            ChangeReport report = analyzer.analyze(
                    context.projectId(),
                    request.orElseThrow().baseSha(),
                    request.orElseThrow().headSha(),
                    phase -> reportPhase(context, phase));
            if (report.base().revisionId() != run.baseRevisionId()
                    || report.head().revisionId() != run.headRevisionId()) {
                return fail(
                        run,
                        "analysis-revision-changed",
                        "A revision of this analysis was indexed again since it was submitted; submit it again.");
            }
            reportPhase(context, AnalysisPhase.PERSIST);
            Instant finished = clock.instant();
            store.store(run.id(), report, Duration.between(started, finished), finished);
            context.progress(AnalysisPhase.PERSIST.label(), AnalysisPhase.COUNT, AnalysisPhase.COUNT);
            log.info("Analysis {} succeeded", run.publicId());
            return JobOutcome.succeeded();
        } catch (AnalysisPhase.LeaseLostException lost) {
            return JobOutcome.retryable("lease-lost", "Another attempt took over the job.");
        } catch (NotFoundException | ConflictException gone) {
            // revision-not-found, -not-ready, -ambiguous or -outdated: the pair can't be analyzed as submitted
            return fail(
                    run, gone.code(), "A revision of this analysis can't be analyzed any more: " + gone.getMessage());
        } catch (RuntimeException unexpected) {
            // A bug or a broken store; the same input would fail again, so don't retry (see the class comment).
            log.error("Analysis {} failed", run.publicId(), unexpected);
            return fail(run, "analysis-failed", "The analysis failed unexpectedly.");
        }
    }

    /** Reports {@code phase} as started and keeps the lease; stops the analysis if the lease is lost. */
    private static void reportPhase(JobContext context, AnalysisPhase phase) {
        context.progress(phase.label(), phase.done(), AnalysisPhase.COUNT);
        if (!context.heartbeat()) {
            throw new AnalysisPhase.LeaseLostException();
        }
    }

    private JobOutcome fail(RunRow run, String code, String detail) {
        queries.markFailed(run.id(), clock.instant());
        String safe = detail.length() > JobOutcome.MAX_DETAIL_LENGTH
                ? detail.substring(0, JobOutcome.MAX_DETAIL_LENGTH)
                : detail;
        return JobOutcome.permanent(code, safe);
    }
}
