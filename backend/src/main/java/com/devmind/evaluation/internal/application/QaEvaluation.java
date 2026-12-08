package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.Dataset;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.QaMetrics;
import com.devmind.evaluation.internal.domain.QaReport;
import com.devmind.evaluation.internal.domain.QaReport.QuestionReport;
import com.devmind.evaluation.internal.domain.QaScorer;
import com.devmind.evaluation.internal.domain.RetrievalReport.RevisionRef;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries.EvaluationRun;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.indexing.IndexedRevision;
import com.devmind.qa.QaApi;
import com.devmind.qa.QaTrace;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * One Q&amp;A evaluation run (M4 step 8, ADR-0011): prepare the dataset and its revisions, answer each question of the
 * split through {@link QaApi} (the chat path without the conversation), score, and write the reports, the review file
 * and the {@code evaluation_run} row. A model failure on one question is reported and the run goes on. No transaction
 * around it: every question calls models (SPRING-2).
 */
@Profile("eval")
@Service
class QaEvaluation {

    private static final Logger log = LoggerFactory.getLogger(QaEvaluation.class);

    private final RunPreparation preparation;
    private final QaApi qa;
    private final RetrievalApi retrieval;
    private final DevMindCheckout checkout;
    private final ReportFiles reports;
    private final EvaluationRunQueries runs;
    private final JsonMapper json;
    private final Clock clock;

    QaEvaluation(
            RunPreparation preparation,
            QaApi qa,
            RetrievalApi retrieval,
            DevMindCheckout checkout,
            ReportFiles reports,
            EvaluationRunQueries runs,
            JsonMapper json,
            Clock clock) {
        this.preparation = preparation;
        this.qa = qa;
        this.retrieval = retrieval;
        this.checkout = checkout;
        this.reports = reports;
        this.runs = runs;
        this.json = json;
        this.clock = clock;
    }

    /**
     * What a run produced.
     *
     * @param runId the {@code evaluation_run} row
     */
    record Outcome(QaReport report, ReportFiles.Written files, long runId) {}

    /**
     * Runs one evaluation.
     *
     * @throws com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException if the dataset is
     *     invalid, or expects files the indexed revision lacks
     * @throws IllegalStateException if the owner doesn't exist or a revision can't be indexed
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if the owner doesn't own the project
     */
    Outcome run(EvaluationProperties settings) {
        DevMindCheckout.State code = checkout.read(settings.repositoryPath());
        Instant createdAt = clock.instant();
        RunPreparation.Prepared prepared = preparation.prepare(settings);
        Dataset dataset = prepared.dataset();

        List<QuestionReport> results = new ArrayList<>();
        int done = 0;
        for (Question question : prepared.questions()) {
            QaTrace trace = qa.trace(prepared.projectInternalId(), prepared.commit(question), question.question());
            QuestionReport result = QaScorer.score(question, trace);
            results.add(result);
            done++;
            QaReport.ModelReport model = result.model();
            log.info(
                    "Evaluated {} ({}/{}): {}{} in {} ms",
                    question.id(),
                    done,
                    prepared.questions().size(),
                    result.mode(),
                    model != null && model.cached() ? ", cached" : "",
                    result.totalMillis());
        }

        QaReport.Pricing pricing = new QaReport.Pricing(
                settings.pricing().inputPerMillion(), settings.pricing().outputPerMillion());
        QaMetrics.Summary summary = QaMetrics.summarize(results, pricing);
        RetrievalConfig retrievalConfig = retrieval.defaultConfig();
        QaApi.Settings qaSettings = qa.settings();
        IndexedRevision first = prepared.indexed().values().iterator().next();
        QaReport report = new QaReport(
                new QaReport.Header(
                        code.commit(),
                        code.dirty(),
                        createdAt,
                        settings.mode().name(),
                        settings.configName(),
                        settings.datasetPath().toString().replace('\\', '/'),
                        dataset.datasetVersion(),
                        prepared.loaded().sha256(),
                        settings.split().name(),
                        dataset.target(),
                        prepared.indexed().values().stream()
                                .map(revision -> new RevisionRef(revision.commitSha(), revision.indexConfigHash()))
                                .toList(),
                        first.embeddingModel(),
                        results.stream()
                                .map(QuestionReport::model)
                                .filter(Objects::nonNull)
                                .map(QaReport.ModelReport::model)
                                .findFirst()
                                .orElse(null),
                        retrievalConfig,
                        qaSettings,
                        pricing,
                        summary.incompleteQuestions() == 0),
                summary,
                results);
        ReportFiles.Written files = reports.write(settings.reportsPath(), report);

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("retrieval", retrievalConfig);
        config.put("qa", qaSettings);
        config.put("chatModel", report.header().chatModel());
        config.put("pricing", pricing);
        long runId = runs.insert(new EvaluationRun(
                prepared.projectInternalId(),
                report.header().dataset(),
                prepared.loaded().sha256(),
                settings.mode().name(),
                settings.configName(),
                settings.split().name(),
                json.writeValueAsString(config),
                json.writeValueAsString(summary),
                files.json().toString().replace('\\', '/'),
                createdAt));
        return new Outcome(report, files, runId);
    }
}
