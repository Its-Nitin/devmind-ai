package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.ImpactReport;
import com.devmind.evaluation.internal.domain.ImpactReviewSummary;
import com.devmind.evaluation.internal.domain.QaMetrics;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Metrics;
import com.devmind.evaluation.internal.domain.ReviewSummary;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Runs one evaluation when the app starts in the {@code eval} profile, then exits: 0 if the run completed, 1 if it
 * failed, a retriever or the model failed on some question, or an analysis failed (M3 step 5, M4 step 8, M5 step 12,
 * TEST-11: never part of {@code mvn verify}). See {@code CLAUDE.md} for the commands.
 */
@Profile("eval")
@Component
class EvaluationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvaluationRunner.class);

    private final RetrievalEvaluation retrieval;
    private final QaEvaluation qa;
    private final ReviewSummaryRun reviewSummary;
    private final ImpactEvaluation impact;
    private final ImpactReviewSummaryRun impactReviewSummary;
    private final EvaluationProperties settings;
    private final ConfigurableApplicationContext context;

    EvaluationRunner(
            RetrievalEvaluation retrieval,
            QaEvaluation qa,
            ReviewSummaryRun reviewSummary,
            ImpactEvaluation impact,
            ImpactReviewSummaryRun impactReviewSummary,
            EvaluationProperties settings,
            ConfigurableApplicationContext context) {
        this.retrieval = retrieval;
        this.qa = qa;
        this.reviewSummary = reviewSummary;
        this.impact = impact;
        this.impactReviewSummary = impactReviewSummary;
        this.settings = settings;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        int exitCode;
        try {
            exitCode = switch (settings.mode()) {
                case RETRIEVAL -> retrieval();
                case QA -> qa();
                case QA_REVIEW_SUMMARY -> reviewSummary();
                case IMPACT -> impact();
                case IMPACT_REVIEW_SUMMARY -> impactReviewSummary();
            };
        } catch (RuntimeException ex) {
            // The runner is a boundary (JAVA-8): report the failure and exit non-zero instead of a stack trace.
            log.error("Evaluation {} failed: {}", settings.configName(), ex.getMessage(), ex);
            exitCode = 1;
        }
        int code = exitCode;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    private int retrieval() {
        RetrievalEvaluation.Outcome outcome = retrieval.run(settings);
        Metrics overall = outcome.report().summary().overall();
        log.info(
                "Evaluation {} done: Recall@5 {}, Recall@10 {}, MRR {}; report {}",
                settings.configName(),
                overall.recallAt5(),
                overall.recallAt10(),
                String.format(Locale.ROOT, "%.3f", overall.mrr()),
                outcome.files().markdown());
        if (!outcome.report().header().complete()) {
            log.warn("A retriever failed or timed out on some questions; the report is marked incomplete");
            return 1;
        }
        return 0;
    }

    private int qa() {
        QaEvaluation.Outcome outcome = qa.run(settings);
        QaMetrics.Summary summary = outcome.report().summary();
        log.info(
                "Evaluation {} done: correct {}, citation validity {}, abstention precision {} recall {}, injection {};"
                        + " report {}, review file {}",
                settings.configName(),
                summary.correct(),
                summary.citationValidity(),
                summary.abstention().precision(),
                summary.abstention().recall(),
                summary.injection(),
                outcome.files().markdown(),
                outcome.files().review());
        if (!outcome.report().header().complete()) {
            log.warn("A retriever or the model failed on some questions; the report is marked incomplete");
            return 1;
        }
        return 0;
    }

    private int impact() {
        ImpactEvaluation.Outcome outcome = impact.run(settings);
        ImpactReport.Summary summary = outcome.report().summary();
        log.info(
                "Evaluation {} done: {} of {} cases; test recall {}, class recall {}, precision {}, changed-symbol"
                        + " recall {}; report {}, review file {}",
                settings.configName(),
                summary.completed(),
                summary.cases(),
                summary.tests().method().recall(),
                summary.tests().classLevel().recall(),
                summary.tests().precision().precision(),
                summary.changed().recall(),
                outcome.files().markdown(),
                outcome.files().review());
        if (!outcome.report().header().complete()) {
            log.warn("Some analyses failed or didn't finish; the report is marked incomplete");
            return 1;
        }
        return 0;
    }

    private int impactReviewSummary() {
        ImpactReviewSummaryRun.Outcome outcome = impactReviewSummary.run(settings);
        ImpactReviewSummary.BasisScore inferred = outcome.summary().byBasis().get("INFERRED");
        ImpactReviewSummary.BasisScore verified = outcome.summary().byBasis().get("VERIFIED");
        log.info(
                "Review of {} summarized: VERIFIED precision {}, INFERRED precision {}; summary {}",
                outcome.summary().report(),
                verified == null ? null : verified.precision(),
                inferred == null ? null : inferred.precision(),
                outcome.markdown());
        return 0;
    }

    private int reviewSummary() {
        ReviewSummaryRun.Outcome outcome = reviewSummary.run(settings);
        ReviewSummary.Summary summary = outcome.summary();
        log.info(
                "Review of {} summarized: {} of {} reviewed, mean factual {}, citation support {}; summary {}",
                summary.report(),
                summary.reviewed(),
                summary.entries(),
                String.format(Locale.ROOT, "%.2f", summary.meanFactual()),
                summary.citationSupport(),
                outcome.markdown());
        return 0;
    }
}
