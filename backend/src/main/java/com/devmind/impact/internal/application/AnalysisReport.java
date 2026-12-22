package com.devmind.impact.internal.application;

import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisStatus;
import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.RecommendedTest;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.domain.Unknown;
import com.devmind.indexing.SymbolKind;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A stored analysis as its owner sees it (M5 step 9). Until it has SUCCEEDED, only the header is set and the lists
 * are empty.
 *
 * @param baseSha the full base commit SHA (API-7)
 * @param headSha the full head commit SHA
 * @param durationMillis how long the analysis took; null until it finishes
 * @param changed the changed symbols, by path, then line
 * @param recommendedTests the tests to run, strongest first
 * @param untested keys of changed methods no test reaches
 * @param verifiedFindings VERIFIED findings stored
 * @param inferredFindings INFERRED findings stored
 * @param aiAnalysis how the model's analysis went; null until it finishes
 */
public record AnalysisReport(
        AnalysisId id,
        AnalysisStatus status,
        String baseRef,
        String headRef,
        String baseSha,
        String headSha,
        Instant createdAt,
        @Nullable Instant finishedAt,
        @Nullable Long durationMillis,
        List<FileChange> files,
        List<ChangedSymbolView> changed,
        List<RecommendedTest> recommendedTests,
        List<String> untested,
        int impactedSymbols,
        boolean impactTruncated,
        int verifiedFindings,
        int inferredFindings,
        List<Unknown> unknowns,
        List<String> warnings,
        RiskAnalysis.@Nullable Status aiAnalysis) {

    public AnalysisReport {
        files = List.copyOf(files);
        changed = List.copyOf(changed);
        recommendedTests = List.copyOf(recommendedTests);
        untested = List.copyOf(untested);
        unknowns = List.copyOf(unknowns);
        warnings = List.copyOf(warnings);
    }

    /**
     * A changed symbol, as it is on its current side.
     *
     * @param previousKey for {@link ChangeType#SIGNATURE_CHANGED}, the key before; null otherwise
     * @param side head, or base for a deleted symbol
     */
    public record ChangedSymbolView(
            String symbolKey,
            ChangeType changeType,
            @Nullable String previousKey,
            Side side,
            SymbolKind kind,
            String path,
            int startLine,
            int endLine,
            boolean test) {}
}
