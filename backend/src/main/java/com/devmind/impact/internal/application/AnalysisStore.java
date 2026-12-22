package com.devmind.impact.internal.application;

import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.internal.application.AnalysisGraph.Edge;
import com.devmind.impact.internal.application.AnalysisGraph.Node;
import com.devmind.impact.internal.application.AnalysisGraph.Role;
import com.devmind.impact.internal.application.AnalysisReport.ChangedSymbolView;
import com.devmind.impact.internal.domain.Basis;
import com.devmind.impact.internal.domain.Category;
import com.devmind.impact.internal.domain.ChangeReport;
import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.ChangedSymbol;
import com.devmind.impact.internal.domain.Confidence;
import com.devmind.impact.internal.domain.EvidenceRef;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.ImpactedSymbol;
import com.devmind.impact.internal.domain.PathHop;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Severity;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.persistence.AnalysisQueries;
import com.devmind.impact.internal.persistence.AnalysisQueries.ChangedRow;
import com.devmind.impact.internal.persistence.AnalysisQueries.FindingRow;
import com.devmind.impact.internal.persistence.AnalysisQueries.ImpactedRow;
import com.devmind.impact.internal.persistence.AnalysisQueries.RunRow;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Writes a {@link ChangeReport} into an analysis's rows, and reads it back as views (M5 step 9). */
@Component
class AnalysisStore {

    private static final TypeReference<List<EvidenceRef>> EVIDENCE = new TypeReference<>() {};
    private static final TypeReference<List<String>> CHECKS = new TypeReference<>() {};

    private final AnalysisQueries queries;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    AnalysisStore(AnalysisQueries queries, PlatformTransactionManager transactionManager, JsonMapper json) {
        this.queries = queries;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
    }

    /** An impacted symbol's path from the change, as stored in {@code impacted_symbol.via_path}. */
    record ViaPath(String seed, List<PathHop> hops) {}

    /** Stores the report of analysis {@code runId} and marks it SUCCEEDED, in one transaction. */
    void store(long runId, ChangeReport report, Duration took, Instant finishedAt) {
        List<ChangedRow> changed = new ArrayList<>();
        for (ChangedSymbol change : report.changed()) {
            RevisionSymbol current = change.current();
            RevisionSymbol base = change.base();
            RevisionSymbol head = change.head();
            changed.add(new ChangedRow(
                    change.symbolKey(),
                    change.changeType().name(),
                    base == null ? null : base.id(),
                    head == null ? null : head.id(),
                    change.changeType() == ChangeType.SIGNATURE_CHANGED && base != null ? base.symbolKey() : null,
                    current.kind().name(),
                    current.path(),
                    current.startLine(),
                    current.endLine(),
                    current.test(),
                    changed.size()));
        }
        List<ImpactedRow> impacted = new ArrayList<>();
        for (ImpactedSymbol reached : report.impact().symbols()) {
            RevisionSymbol symbol = reached.symbol();
            impacted.add(new ImpactedRow(
                    reached.side().name(),
                    symbol.id(),
                    symbol.symbolKey(),
                    symbol.kind().name(),
                    symbol.path(),
                    symbol.startLine(),
                    symbol.endLine(),
                    reached.depth(),
                    json.writeValueAsString(new ViaPath(reached.seedKey(), reached.path())),
                    symbol.test()));
        }
        List<FindingRow> findings = new ArrayList<>();
        String inferredValidation = json.writeValueAsString(
                Map.of("prompt", RiskAnalyst.PROMPT.id() + ".v" + RiskAnalyst.PROMPT.version()));
        for (Finding finding : report.findings()) {
            findings.add(new FindingRow(
                    finding.category().name(),
                    finding.severity().name(),
                    finding.confidence().name(),
                    finding.basis().name(),
                    finding.title(),
                    finding.rationale(),
                    json.writeValueAsString(finding.evidence()),
                    json.writeValueAsString(finding.recommendedChecks()),
                    finding.basis() == Basis.INFERRED ? inferredValidation : "{}",
                    findings.size()));
        }
        AnalysisSummary summary = new AnalysisSummary(
                report.base().commitSha(),
                report.head().commitSha(),
                took.toMillis(),
                report.files(),
                report.tests().tests(),
                report.tests().untested().stream().map(ChangedSymbol::symbolKey).toList(),
                impacted.size(),
                report.impact().truncated(),
                report.unknowns(),
                report.warnings(),
                report.risk());
        String summaryJson = json.writeValueAsString(summary);
        transaction.executeWithoutResult(
                status -> queries.storeReport(runId, summaryJson, changed, impacted, findings, finishedAt));
    }

    /** The summary as stored. */
    AnalysisSummary summary(RunRow run) {
        return json.readValue(run.summary(), AnalysisSummary.class);
    }

    /** The analysis as its owner sees it; the lists are empty until it has SUCCEEDED. */
    AnalysisReport report(RunRow run) {
        AnalysisSummary summary = summary(run);
        List<ChangedSymbolView> changed = queries.changed(run.id()).stream()
                .map(row -> new ChangedSymbolView(
                        row.symbolKey(),
                        ChangeType.valueOf(row.changeType()),
                        row.baseSymbolKey(),
                        row.headSymbolId() == null ? Side.BASE : Side.HEAD,
                        SymbolKind.valueOf(row.kind()),
                        row.path(),
                        row.startLine(),
                        row.endLine(),
                        row.test()))
                .toList();
        List<FindingRow> findings = queries.findings(run.id(), null, null);
        int verified = (int) findings.stream()
                .filter(row -> row.basis().equals(Basis.VERIFIED.name()))
                .count();
        RiskAnalysis risk = summary.risk();
        return new AnalysisReport(
                new AnalysisId(run.publicId()),
                AnalysisStatus.valueOf(run.status()),
                run.baseRef(),
                run.headRef(),
                summary.baseSha(),
                summary.headSha(),
                run.createdAt(),
                run.finishedAt(),
                summary.durationMillis(),
                summary.files(),
                changed,
                summary.recommendedTests(),
                summary.untested(),
                summary.impactedSymbols(),
                summary.impactTruncated(),
                verified,
                findings.size() - verified,
                summary.unknowns(),
                summary.warnings(),
                risk == null ? null : risk.status());
    }

    /** The analysis's findings in report order, optionally of one basis and severity. */
    List<Finding> findings(long runId, @Nullable Basis basis, @Nullable Severity severity) {
        return queries
                .findings(runId, basis == null ? null : basis.name(), severity == null ? null : severity.name())
                .stream()
                .map(row -> new Finding(
                        Category.valueOf(row.category()),
                        Severity.valueOf(row.severity()),
                        Confidence.valueOf(row.confidence()),
                        Basis.valueOf(row.basis()),
                        row.title(),
                        row.rationale(),
                        json.readValue(row.evidence(), EVIDENCE),
                        json.readValue(row.recommendedTests(), CHECKS)))
                .toList();
    }

    /**
     * The changed symbols and their dependents as a graph: changed symbols first, then impacted ones nearest first,
     * at most {@code maxNodes}, with the impact paths' edges between included nodes.
     */
    AnalysisGraph graph(RunRow run, int maxNodes) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        boolean truncated = summary(run).impactTruncated();
        for (ChangedRow row : queries.changed(run.id())) {
            Side side = row.headSymbolId() == null ? Side.BASE : Side.HEAD;
            String id = nodeId(side, row.symbolKey());
            if (nodes.size() >= maxNodes) {
                truncated = true;
                break;
            }
            nodes.putIfAbsent(
                    id,
                    new Node(
                            id,
                            row.symbolKey(),
                            side,
                            SymbolKind.valueOf(row.kind()),
                            row.path(),
                            row.startLine(),
                            row.endLine(),
                            Role.CHANGED,
                            ChangeType.valueOf(row.changeType()),
                            0,
                            row.test()));
        }
        List<ImpactedRow> impacted = queries.impacted(run.id());
        List<ImpactedRow> included = new ArrayList<>();
        for (ImpactedRow row : impacted) {
            Side side = Side.valueOf(row.side());
            String id = nodeId(side, row.symbolKey());
            if (nodes.containsKey(id)) {
                included.add(row); // also a change: keep its CHANGED node, but draw its path
                continue;
            }
            if (nodes.size() >= maxNodes) {
                truncated = true;
                continue;
            }
            nodes.put(
                    id,
                    new Node(
                            id,
                            row.symbolKey(),
                            side,
                            SymbolKind.valueOf(row.kind()),
                            row.path(),
                            row.startLine(),
                            row.endLine(),
                            Role.IMPACTED,
                            null,
                            row.depth(),
                            row.test()));
            included.add(row);
        }
        Set<Edge> edges = new LinkedHashSet<>();
        for (ImpactedRow row : included) {
            Side side = Side.valueOf(row.side());
            for (PathHop hop : json.readValue(row.viaPath(), ViaPath.class).hops()) {
                String source = nodeId(side, hop.sourceKey());
                String target = nodeId(side, hop.targetKey());
                if (nodes.containsKey(source) && nodes.containsKey(target)) {
                    edges.add(new Edge(source, target, hop.relation(), hop.provenance()));
                }
            }
        }
        return new AnalysisGraph(List.copyOf(nodes.values()), List.copyOf(edges), truncated);
    }

    private static String nodeId(Side side, String symbolKey) {
        return side + ":" + symbolKey;
    }
}
