package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.domain.ImpactDataset;
import com.devmind.evaluation.internal.domain.ImpactDataset.Case;
import com.devmind.evaluation.internal.domain.ImpactDatasetValidator;
import com.devmind.evaluation.internal.domain.ImpactReport;
import com.devmind.evaluation.internal.domain.ImpactReport.CaseReport;
import com.devmind.evaluation.internal.domain.ImpactScorer;
import com.devmind.evaluation.internal.domain.QaReport;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries.EvaluationRun;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.identity.UserDirectory;
import com.devmind.identity.UserId;
import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisRef;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.ImpactApi;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.GraphDirection;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolGraphApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * One impact evaluation run (M5 step 12, ADR-0011). For each case of the dataset: make sure the base and the case's
 * head commit are indexed, analyze base…head through {@link ImpactApi}, wait for it, and score the report against the
 * recorded ground truth. Then write the reports, the findings review file and the {@code evaluation_run} row. A case
 * that can't be indexed or analyzed is reported as such, and the run goes on. No transaction around it: analyses call
 * models (SPRING-2).
 *
 * <p>The head commits must be in the project's repository: {@code evaluation/impact/prepare-heads.ps1} makes them.
 */
@Profile("eval")
@Service
class ImpactEvaluation {

    /** How many hops up a test class's {@code extends} chain the matcher looks. */
    private static final int SUPERCLASS_DEPTH = 5;

    private static final Logger log = LoggerFactory.getLogger(ImpactEvaluation.class);

    private final DatasetFile datasets;
    private final UserDirectory users;
    private final ProjectAccessPolicy accessPolicy;
    private final RevisionPreparation revisions;
    private final ImpactApi impact;
    private final RevisionSnapshotApi snapshots;
    private final SymbolGraphApi graph;
    private final DevMindCheckout checkout;
    private final ReportFiles reports;
    private final EvaluationRunQueries runs;
    private final JsonMapper json;
    private final Clock clock;

    ImpactEvaluation(
            DatasetFile datasets,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            RevisionPreparation revisions,
            ImpactApi impact,
            RevisionSnapshotApi snapshots,
            SymbolGraphApi graph,
            DevMindCheckout checkout,
            ReportFiles reports,
            EvaluationRunQueries runs,
            JsonMapper json,
            Clock clock) {
        this.datasets = datasets;
        this.users = users;
        this.accessPolicy = accessPolicy;
        this.revisions = revisions;
        this.impact = impact;
        this.snapshots = snapshots;
        this.graph = graph;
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
    record Outcome(ImpactReport report, ReportFiles.Written files, long runId) {}

    /**
     * Runs one evaluation.
     *
     * @throws DatasetInvalidException if the dataset is invalid, or a patch or failing-tests file is missing
     * @throws IllegalStateException if the owner doesn't exist, no project is named, or the base can't be indexed
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if the owner doesn't own the project
     */
    Outcome run(EvaluationProperties settings) {
        DevMindCheckout.State code = checkout.read(settings.repositoryPath());
        Instant createdAt = clock.instant();
        DatasetFile.LoadedImpact loaded = datasets.readImpact(settings.datasetPath());
        ImpactDataset dataset = loaded.dataset();
        ImpactDatasetValidator.validate(dataset);
        Map<String, Set<String>> failing = failingTests(dataset, settings.repositoryPath());

        UserId owner = users.findByEmail(settings.ownerEmail())
                .orElseThrow(() -> new IllegalStateException("No user " + settings.ownerEmail() + " to run as"));
        ProjectId project = new ProjectId(settings.requireProjectId());
        long projectId = accessPolicy.requireOwner(owner, project);
        IndexedRevision base = ready(settings, owner, project, projectId, dataset.baseRevision());

        List<CaseReport> results = new ArrayList<>();
        Map<String, List<AnalysisReportView.Finding>> findings = new LinkedHashMap<>();
        int done = 0;
        for (Case item : dataset.cases()) {
            CaseReport result;
            try {
                IndexedRevision head = ready(settings, owner, project, projectId, item.headCommit());
                AnalysisReportView report = analyze(settings, projectId, base, head);
                Set<String> failed = Objects.requireNonNull(failing.get(item.id()));
                result = ImpactScorer.score(item, failed, superclasses(head, failed), report);
                findings.put(item.id(), report.findings());
            } catch (RuntimeException ex) {
                // One case's failure is the report's to show; the other cases still run (like a QA question).
                log.warn("Case {} wasn't scored: {}", item.id(), ex.getMessage());
                result = ImpactScorer.error(item, "ERROR", String.valueOf(ex.getMessage()));
            }
            results.add(result);
            done++;
            log.info(
                    "Evaluated {} ({}/{}): {}, {} of {} failing tests covered",
                    item.id(),
                    done,
                    dataset.cases().size(),
                    result.status(),
                    result.tests().method().matched(),
                    result.tests().method().expected());
        }

        QaReport.Pricing pricing = new QaReport.Pricing(
                settings.pricing().inputPerMillion(), settings.pricing().outputPerMillion());
        ImpactReport.Summary summary = ImpactScorer.summarize(results, pricing);
        String chatModel = results.stream()
                .map(CaseReport::model)
                .filter(Objects::nonNull)
                .map(ImpactReport.ModelReport::model)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        ImpactReport report = new ImpactReport(
                new ImpactReport.Header(
                        code.commit(),
                        code.dirty(),
                        createdAt,
                        settings.mode().name(),
                        settings.configName(),
                        settings.datasetPath().toString().replace('\\', '/'),
                        dataset.datasetVersion(),
                        loaded.sha256(),
                        dataset.target(),
                        dataset.baseRevision(),
                        chatModel,
                        pricing,
                        summary.completed() == summary.cases()),
                summary,
                results);
        ReportFiles.Written files = reports.write(settings.reportsPath(), report, findings);

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("target", dataset.target());
        config.put("baseRevision", dataset.baseRevision());
        config.put("baseIndexConfigHash", base.indexConfigHash());
        config.put("chatModel", chatModel);
        config.put("pricing", pricing);
        long runId = runs.insert(new EvaluationRun(
                projectId,
                report.header().dataset(),
                loaded.sha256(),
                settings.mode().name(),
                settings.configName(),
                EvaluationProperties.Split.ALL.name(),
                json.writeValueAsString(config),
                json.writeValueAsString(summary),
                files.json().toString().replace('\\', '/'),
                createdAt));
        return new Outcome(report, files, runId);
    }

    private IndexedRevision ready(
            EvaluationProperties settings, UserId owner, ProjectId project, long projectId, String commit) {
        return revisions.ready(
                owner, project, projectId, commit, settings.indexTimeout(), settings.indexPollInterval());
    }

    /** Queues base…head (or finds the analysis already done for the pair) and waits for it to end. */
    private AnalysisReportView analyze(
            EvaluationProperties settings, long projectId, IndexedRevision base, IndexedRevision head) {
        AnalysisRef started = impact.startAnalysis(projectId, base.commitSha(), head.commitSha());
        AnalysisId id = started.id();
        long deadline = System.nanoTime() + settings.analysisTimeout().toNanos();
        AnalysisStatus status = started.status();
        while (status != AnalysisStatus.SUCCEEDED && status != AnalysisStatus.FAILED) {
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException(
                        "Analysis " + id.value() + " didn't finish within " + settings.analysisTimeout());
            }
            try {
                Thread.sleep(settings.indexPollInterval());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for analysis " + id.value(), ex);
            }
            status = impact.status(projectId, id);
        }
        return impact.report(projectId, id);
    }

    /**
     * For each failing test's class, the classes it extends in the head revision, found through {@code EXTENDS}
     * edges. A class the index doesn't have extends nothing.
     */
    private Map<String, Set<String>> superclasses(IndexedRevision head, Set<String> failing) {
        Set<String> classes = new TreeSet<>();
        failing.forEach(test -> {
            int hash = test.indexOf('#');
            classes.add((hash < 0 ? test : test.substring(0, hash)).replace('$', '.'));
        });
        if (classes.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> typeIds = new HashMap<>();
        Map<Long, String> typeKeys = new HashMap<>();
        for (RevisionSymbol symbol : snapshots.symbols(head.revisionId())) {
            if (symbol.kind().isType()) {
                typeIds.put(symbol.symbolKey(), symbol.id());
                typeKeys.put(symbol.id(), symbol.symbolKey());
            }
        }
        Map<String, Set<String>> superclasses = new HashMap<>();
        for (String className : classes) {
            Long id = typeIds.get(className);
            if (id == null) {
                continue;
            }
            Set<String> found = new LinkedHashSet<>();
            graph.traverse(
                            head.revisionId(),
                            Set.of(id),
                            GraphDirection.OUT,
                            Set.of(EdgeRelation.EXTENDS),
                            SUPERCLASS_DEPTH)
                    .reached()
                    .forEach(node -> {
                        String key = typeKeys.get(node.symbolId());
                        if (key != null) {
                            found.add(key);
                        }
                    });
            superclasses.put(className, found);
        }
        return superclasses;
    }

    /** Reads every case's failing tests, and fails if a patch or failing-tests file is missing. */
    private static Map<String, Set<String>> failingTests(ImpactDataset dataset, Path repositoryRoot) {
        List<String> problems = new ArrayList<>();
        Map<String, Set<String>> failing = new HashMap<>();
        for (Case item : dataset.cases()) {
            if (!Files.isRegularFile(repositoryRoot.resolve(item.patch()))) {
                problems.add(item.id() + ": no patch file " + item.patch());
            }
            Path file = repositoryRoot.resolve(item.failingTests());
            if (!Files.isRegularFile(file)) {
                problems.add(item.id() + ": no failing-tests file " + item.failingTests());
                continue;
            }
            try {
                Set<String> tests = new LinkedHashSet<>();
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        tests.add(line.strip());
                    }
                }
                failing.put(item.id(), tests);
            } catch (IOException ex) {
                throw new UncheckedIOException("Can't read " + file, ex);
            }
        }
        if (!problems.isEmpty()) {
            throw new DatasetInvalidException(problems);
        }
        return failing;
    }
}
