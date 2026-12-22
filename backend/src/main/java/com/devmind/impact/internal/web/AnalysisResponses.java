package com.devmind.impact.internal.web;

import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.internal.application.AnalysisGraph;
import com.devmind.impact.internal.application.AnalysisReport;
import com.devmind.impact.internal.domain.Basis;
import com.devmind.impact.internal.domain.Category;
import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.Confidence;
import com.devmind.impact.internal.domain.EvidenceRef;
import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.RecommendedTest;
import com.devmind.impact.internal.domain.RecommendedTest.Granularity;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Severity;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.domain.TestReason;
import com.devmind.impact.internal.domain.Unknown;
import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.SymbolKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The analysis endpoints' bodies (M5 step 9). IDs are public UUIDs and symbols are named by key, path and lines;
 * internal symbol and call IDs never appear (API-5). Commits are full SHAs (API-7); times are ISO-8601 UTC (API-9).
 */
final class AnalysisResponses {

    private AnalysisResponses() {}

    /** The queued (or already existing) analysis; poll its job at {@code Location}. */
    record AnalysisStartedResponse(UUID analysisId, UUID jobId, AnalysisStatus status) {}

    /**
     * An analysis and, once it has SUCCEEDED, its report. Until then the lists are empty.
     *
     * @param durationMillis how long the analysis took; null until it finishes
     * @param untested keys of changed methods that no test reaches
     * @param aiAnalysis how the model's risk analysis went: COMPLETED, SKIPPED or UNAVAILABLE; null until it finishes
     */
    record AnalysisResponse(
            UUID analysisId,
            AnalysisStatus status,
            String baseRef,
            String headRef,
            String baseRevision,
            String headRevision,
            Instant createdAt,
            @Nullable Instant finishedAt,
            @Nullable Long durationMillis,
            List<FileChangeResponse> files,
            List<ChangedSymbolResponse> changedSymbols,
            List<RecommendedTestResponse> recommendedTests,
            List<String> untested,
            int impactedSymbols,
            boolean impactTruncated,
            FindingCountsResponse findings,
            List<UnknownResponse> unknowns,
            List<String> warnings,
            RiskAnalysis.@Nullable Status aiAnalysis) {

        static AnalysisResponse of(AnalysisReport report) {
            return new AnalysisResponse(
                    report.id().value(),
                    report.status(),
                    report.baseRef(),
                    report.headRef(),
                    report.baseSha(),
                    report.headSha(),
                    report.createdAt(),
                    report.finishedAt(),
                    report.durationMillis(),
                    report.files().stream().map(FileChangeResponse::of).toList(),
                    report.changed().stream().map(ChangedSymbolResponse::of).toList(),
                    report.recommendedTests().stream()
                            .map(RecommendedTestResponse::of)
                            .toList(),
                    report.untested(),
                    report.impactedSymbols(),
                    report.impactTruncated(),
                    new FindingCountsResponse(report.verifiedFindings(), report.inferredFindings()),
                    report.unknowns().stream().map(UnknownResponse::of).toList(),
                    report.warnings(),
                    report.aiAnalysis());
        }
    }

    /**
     * A path that differs.
     *
     * @param previousPath the base path of a RENAMED file; null otherwise
     * @param hunks line edits of a MODIFIED file
     */
    record FileChangeResponse(
            String path, FileChange.Kind kind, @Nullable String previousPath, int hunks) {

        static FileChangeResponse of(FileChange file) {
            return new FileChangeResponse(
                    file.path(), file.kind(), file.previousPath(), file.hunks().size());
        }
    }

    /**
     * A changed symbol, on its current side.
     *
     * @param previousKey for SIGNATURE_CHANGED, the key before the change
     * @param side HEAD, or BASE for a deleted symbol: the revision whose lines {@code startLine..endLine} refer to
     */
    record ChangedSymbolResponse(
            String symbolKey,
            ChangeType changeType,
            @Nullable String previousKey,
            Side side,
            SymbolKind kind,
            String path,
            int startLine,
            int endLine,
            boolean test) {

        static ChangedSymbolResponse of(AnalysisReport.ChangedSymbolView change) {
            return new ChangedSymbolResponse(
                    change.symbolKey(),
                    change.changeType(),
                    change.previousKey(),
                    change.side(),
                    change.kind(),
                    change.path(),
                    change.startLine(),
                    change.endLine(),
                    change.test());
        }
    }

    /**
     * A test to run, in the head revision.
     *
     * @param granularity METHOD, or CLASS for every test method of the class
     * @param reasons strongest first
     */
    record RecommendedTestResponse(
            String testSymbolKey,
            String path,
            int startLine,
            int endLine,
            Granularity granularity,
            Confidence confidence,
            List<TestReasonResponse> reasons) {

        static RecommendedTestResponse of(RecommendedTest test) {
            return new RecommendedTestResponse(
                    test.testSymbolKey(),
                    test.path(),
                    test.startLine(),
                    test.endLine(),
                    test.granularity(),
                    test.confidence(),
                    test.reasons().stream().map(TestReasonResponse::of).toList());
        }
    }

    /**
     * Why a test is recommended.
     *
     * @param changedSymbolKey the change it covers; for NAMING_CONVENTION, the changed type
     * @param description the reason as a sentence, with the path from the test for REACHES
     */
    record TestReasonResponse(
            TestReason.Kind kind, String changedSymbolKey, Confidence confidence, String description) {

        static TestReasonResponse of(TestReason reason) {
            return new TestReasonResponse(
                    reason.kind(), reason.changedSymbolKey(), reason.confidence(), reason.describe());
        }
    }

    /** Findings stored, by basis. */
    record FindingCountsResponse(int verified, int inferred) {}

    /** Something the analysis couldn't check, reported as such rather than as "no change" or "no risk". */
    record UnknownResponse(Unknown.Kind kind, String detail) {

        static UnknownResponse of(Unknown unknown) {
            return new UnknownResponse(unknown.kind(), unknown.detail());
        }
    }

    /**
     * A risk of the change. VERIFIED findings are computed by rules; INFERRED ones are the model's claims, validated
     * against the evidence it was given but not proven (AI-12).
     *
     * @param rationale for INFERRED findings, the model's text
     * @param evidence the lines it rests on, never empty
     * @param recommendedChecks the model's suggested checks; empty for VERIFIED findings
     */
    record AnalysisFindingResponse(
            Category category,
            Severity severity,
            Confidence confidence,
            Basis basis,
            String title,
            String rationale,
            List<FindingEvidenceResponse> evidence,
            List<String> recommendedChecks) {

        static AnalysisFindingResponse of(Finding finding) {
            return new AnalysisFindingResponse(
                    finding.category(),
                    finding.severity(),
                    finding.confidence(),
                    finding.basis(),
                    finding.title(),
                    finding.rationale(),
                    finding.evidence().stream().map(FindingEvidenceResponse::of).toList(),
                    finding.recommendedChecks());
        }
    }

    /**
     * Lines a finding rests on.
     *
     * @param side the revision the lines are in
     * @param symbolKey the symbol there; null for an edit outside every symbol
     */
    record FindingEvidenceResponse(Side side, @Nullable String symbolKey, String path, int startLine, int endLine) {

        static FindingEvidenceResponse of(EvidenceRef ref) {
            return new FindingEvidenceResponse(ref.side(), ref.symbolKey(), ref.path(), ref.startLine(), ref.endLine());
        }
    }

    /**
     * The changed symbols and what depends on them.
     *
     * @param truncated whether nodes were left out, by the node limit or a limit of the analysis
     */
    record AnalysisGraphResponse(List<GraphNodeResponse> nodes, List<GraphEdgeResponse> edges, boolean truncated) {

        static AnalysisGraphResponse of(AnalysisGraph graph) {
            return new AnalysisGraphResponse(
                    graph.nodes().stream().map(GraphNodeResponse::of).toList(),
                    graph.edges().stream().map(GraphEdgeResponse::of).toList(),
                    graph.truncated());
        }
    }

    /**
     * A symbol of the graph.
     *
     * @param id unique within the graph: side and symbol key, e.g. {@code HEAD:a.B#f()}
     * @param changeType for a CHANGED node; null for an IMPACTED one
     * @param depth hops from the nearest change; 0 for a changed symbol
     */
    record GraphNodeResponse(
            String id,
            String symbolKey,
            Side side,
            SymbolKind kind,
            String path,
            int startLine,
            int endLine,
            AnalysisGraph.Role role,
            @Nullable ChangeType changeType,
            int depth,
            boolean test) {

        static GraphNodeResponse of(AnalysisGraph.Node node) {
            return new GraphNodeResponse(
                    node.id(),
                    node.symbolKey(),
                    node.side(),
                    node.kind(),
                    node.path(),
                    node.startLine(),
                    node.endLine(),
                    node.role(),
                    node.changeType(),
                    node.depth(),
                    node.test());
        }
    }

    /** An edge of the index between two nodes, in its own direction. */
    record GraphEdgeResponse(String source, String target, EdgeRelation relation, EdgeProvenance provenance) {

        static GraphEdgeResponse of(AnalysisGraph.Edge edge) {
            return new GraphEdgeResponse(edge.source(), edge.target(), edge.relation(), edge.provenance());
        }
    }
}
