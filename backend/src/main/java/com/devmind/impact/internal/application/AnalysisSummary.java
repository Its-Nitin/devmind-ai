package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.RecommendedTest;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Unknown;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code analysis_run.summary} (M5 step 9): what the report holds beyond its symbol and finding rows. Written as JSON
 * at submit with the commits only, and in full when the job finishes.
 *
 * @param baseSha the full base commit SHA (API-7)
 * @param headSha the full head commit SHA
 * @param durationMillis how long the job's analysis took; null until it finishes
 * @param files the paths that differ, by path
 * @param recommendedTests the tests to run, strongest first
 * @param untested keys of changed methods no test reaches
 * @param impactedSymbols impacted symbols stored
 * @param impactTruncated whether a limit cut the impact
 * @param risk how the model's analysis went; null until it finishes. Its {@code llmCallId} is never sent to clients
 *     (API-5)
 */
record AnalysisSummary(
        String baseSha,
        String headSha,
        @Nullable Long durationMillis,
        List<FileChange> files,
        List<RecommendedTest> recommendedTests,
        List<String> untested,
        int impactedSymbols,
        boolean impactTruncated,
        List<Unknown> unknowns,
        List<String> warnings,
        @Nullable RiskAnalysis risk) {

    AnalysisSummary {
        files = List.copyOf(files);
        recommendedTests = List.copyOf(recommendedTests);
        untested = List.copyOf(untested);
        unknowns = List.copyOf(unknowns);
        warnings = List.copyOf(warnings);
    }

    /** Before the job has run: the commits only. */
    static AnalysisSummary submitted(String baseSha, String headSha) {
        return new AnalysisSummary(
                baseSha, headSha, null, List.of(), List.of(), List.of(), 0, false, List.of(), List.of(), null);
    }
}
