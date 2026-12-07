package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.Dataset;
import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.DatasetValidator;
import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.domain.QuestionScorer;
import com.devmind.evaluation.internal.domain.RetrievalMetrics;
import com.devmind.evaluation.internal.domain.RetrievalReport;
import com.devmind.evaluation.internal.domain.RetrievalReport.CandidateReport;
import com.devmind.evaluation.internal.domain.RetrievalReport.EvidenceSignals;
import com.devmind.evaluation.internal.domain.RetrievalReport.Header;
import com.devmind.evaluation.internal.domain.RetrievalReport.QuestionReport;
import com.devmind.evaluation.internal.domain.RetrievalReport.RevisionRef;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries.EvaluationRun;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.identity.UserDirectory;
import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.retrieval.FusedCandidate;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalResult;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * One retrieval evaluation run (M3 step 5, ADR-0011): load and validate the dataset, make sure every commit it asks at
 * is indexed, retrieve for each question of the split, score, and write the reports and the {@code evaluation_run}
 * row. No transaction around it: retrieval calls the embedding model (SPRING-2).
 */
@Profile("eval")
@Service
class RetrievalEvaluation {

    /** Candidates each question's report lists. */
    static final int REPORTED_CANDIDATES = 10;

    private static final Logger log = LoggerFactory.getLogger(RetrievalEvaluation.class);

    private final DatasetFile datasets;
    private final UserDirectory users;
    private final ProjectAccessPolicy accessPolicy;
    private final RevisionPreparation revisions;
    private final IndexingApi indexing;
    private final RetrievalApi retrieval;
    private final DevMindCheckout checkout;
    private final ReportFiles reports;
    private final EvaluationRunQueries runs;
    private final JsonMapper json;
    private final Clock clock;

    RetrievalEvaluation(
            DatasetFile datasets,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            RevisionPreparation revisions,
            IndexingApi indexing,
            RetrievalApi retrieval,
            DevMindCheckout checkout,
            ReportFiles reports,
            EvaluationRunQueries runs,
            JsonMapper json,
            Clock clock) {
        this.datasets = datasets;
        this.users = users;
        this.accessPolicy = accessPolicy;
        this.revisions = revisions;
        this.indexing = indexing;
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
    record Outcome(RetrievalReport report, ReportFiles.Written files, long runId) {}

    /**
     * Runs one evaluation.
     *
     * @throws DatasetInvalidException if the dataset is invalid, or expects files the indexed revision lacks
     * @throws IllegalStateException if the owner doesn't exist or a revision can't be indexed
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if the owner doesn't own the project
     */
    Outcome run(EvaluationProperties settings) {
        DevMindCheckout.State code = checkout.read(settings.repositoryPath());
        Instant createdAt = clock.instant();
        DatasetFile.Loaded loaded = datasets.read(settings.datasetPath());
        Dataset dataset = loaded.dataset();
        DatasetValidator.validate(dataset);
        List<Question> questions = dataset.questions().stream()
                .filter(question -> settings.split().includes(question.split()))
                .toList();
        if (questions.isEmpty()) {
            throw new DatasetInvalidException(List.of("the " + settings.split() + " split has no questions"));
        }

        UserId owner = users.findByEmail(settings.ownerEmail())
                .orElseThrow(() -> new IllegalStateException("No user " + settings.ownerEmail() + " to run as"));
        ProjectId project = new ProjectId(settings.projectId());
        long projectInternalId = accessPolicy.requireOwner(owner, project);
        Map<String, IndexedRevision> indexed = prepare(settings, dataset, questions, owner, project, projectInternalId);
        checkPaths(dataset, questions, indexed);

        RetrievalConfig config = retrieval.defaultConfig();
        List<QuestionReport> results = new ArrayList<>();
        for (Question question : questions) {
            String commit = question.revisionOr(dataset.revision());
            RetrievalResult result = retrieval.retrieve(projectInternalId, commit, question.question(), config);
            results.add(report(question, commit, result));
            log.info(
                    "Evaluated {} in {} ms", question.id(), result.diagnostics().totalMillis());
        }
        RetrievalMetrics.Summary summary = RetrievalMetrics.summarize(results);
        IndexedRevision first = indexed.values().iterator().next();
        RetrievalReport report = new RetrievalReport(
                new Header(
                        code.commit(),
                        code.dirty(),
                        createdAt,
                        settings.mode().name(),
                        settings.configName(),
                        settings.datasetPath().toString().replace('\\', '/'),
                        dataset.datasetVersion(),
                        loaded.sha256(),
                        settings.split().name(),
                        dataset.target(),
                        indexed.values().stream()
                                .map(revision -> new RevisionRef(revision.commitSha(), revision.indexConfigHash()))
                                .toList(),
                        first.embeddingModel(),
                        config,
                        summary.incompleteQuestions() == 0),
                summary,
                results);
        ReportFiles.Written files = reports.write(settings.reportsPath(), report);
        long runId = runs.insert(new EvaluationRun(
                projectInternalId,
                report.header().dataset(),
                loaded.sha256(),
                settings.mode().name(),
                settings.configName(),
                settings.split().name(),
                json.writeValueAsString(config),
                json.writeValueAsString(summary),
                files.json().toString().replace('\\', '/'),
                createdAt));
        return new Outcome(report, files, runId);
    }

    /** The READY revision of every commit the questions ask at, in order of first use, indexing any that's missing. */
    private Map<String, IndexedRevision> prepare(
            EvaluationProperties settings,
            Dataset dataset,
            List<Question> questions,
            UserId owner,
            ProjectId project,
            long projectInternalId) {
        Set<String> commits = new LinkedHashSet<>();
        questions.forEach(question -> commits.add(question.revisionOr(dataset.revision())));
        Map<String, IndexedRevision> indexed = new LinkedHashMap<>();
        for (String commit : commits) {
            indexed.put(
                    commit,
                    revisions.ready(
                            owner,
                            project,
                            projectInternalId,
                            commit,
                            settings.indexTimeout(),
                            settings.indexPollInterval()));
        }
        return indexed;
    }

    /** Fails if a question expects a file its revision doesn't have: the label is wrong, not the retrieval. */
    private void checkPaths(Dataset dataset, List<Question> questions, Map<String, IndexedRevision> indexed) {
        List<String> problems = new ArrayList<>();
        for (Question question : questions) {
            IndexedRevision revision = Objects.requireNonNull(indexed.get(question.revisionOr(dataset.revision())));
            List<String> paths =
                    question.expected().stream().map(Expected::path).distinct().toList();
            for (String missing : indexing.missingPaths(revision.revisionId(), paths)) {
                problems.add(question.id() + ": " + missing + " isn't in revision " + revision.commitSha());
            }
        }
        if (!problems.isEmpty()) {
            throw new DatasetInvalidException(problems);
        }
    }

    private static QuestionReport report(Question question, String commit, RetrievalResult result) {
        QuestionScorer.Score score = QuestionScorer.score(question, result.candidates(), result.evidence());
        List<FusedCandidate> top = result.candidates()
                .subList(0, Math.min(REPORTED_CANDIDATES, result.candidates().size()));
        List<CandidateReport> candidates = IntStream.range(0, top.size())
                .mapToObj(i -> {
                    FusedCandidate candidate = top.get(i);
                    return new CandidateReport(
                            i + 1,
                            candidate.path(),
                            candidate.symbol(),
                            candidate.startLine(),
                            candidate.endLine(),
                            candidate.fusedScore(),
                            candidate.ranks(),
                            question.expected().stream()
                                    .anyMatch(expected -> QuestionScorer.matches(expected, candidate)));
                })
                .toList();
        return new QuestionReport(
                question.id(),
                question.category(),
                question.split(),
                commit,
                question.question(),
                question.mustAbstain(),
                !question.mustAbstain() && score.hitAt(REPORTED_CANDIDATES),
                score,
                candidates,
                result.diagnostics().lexicalMode(),
                result.diagnostics().runs(),
                EvidenceSignals.of(result.evidence()),
                result.diagnostics().totalMillis());
    }
}
