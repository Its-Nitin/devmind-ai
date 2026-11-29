package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.RetrievalMetrics.Metrics;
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
 * failed or a retriever failed on some question (M3 step 5, TEST-11: never part of {@code mvn verify}). See {@code
 * CLAUDE.md} for the command.
 */
@Profile("eval")
@Component
class EvaluationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvaluationRunner.class);

    private final RetrievalEvaluation evaluation;
    private final EvaluationProperties settings;
    private final ConfigurableApplicationContext context;

    EvaluationRunner(
            RetrievalEvaluation evaluation, EvaluationProperties settings, ConfigurableApplicationContext context) {
        this.evaluation = evaluation;
        this.settings = settings;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        int exitCode;
        try {
            RetrievalEvaluation.Outcome outcome = evaluation.run(settings);
            Metrics overall = outcome.report().summary().overall();
            log.info(
                    "Evaluation {} done: Recall@5 {}, Recall@10 {}, MRR {}; report {}",
                    settings.configName(),
                    overall.recallAt5(),
                    overall.recallAt10(),
                    String.format(java.util.Locale.ROOT, "%.3f", overall.mrr()),
                    outcome.files().markdown());
            exitCode = outcome.report().header().complete() ? 0 : 1;
            if (exitCode != 0) {
                log.warn("A retriever failed or timed out on some questions; the report is marked incomplete");
            }
        } catch (RuntimeException ex) {
            // The runner is a boundary (JAVA-8): report the failure and exit non-zero instead of a stack trace.
            log.error("Evaluation {} failed: {}", settings.configName(), ex.getMessage(), ex);
            exitCode = 1;
        }
        int code = exitCode;
        System.exit(SpringApplication.exit(context, () -> code));
    }
}
