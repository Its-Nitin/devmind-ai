package com.devmind.impact;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * An analysis's report as another module reads it (M5 step 12, for the impact evaluation). It holds what the REST
 * report, its findings and the model's audit hold, without internal IDs (API-5). Enumerated values are their names
 * as text, so the impact module's internal types stay internal. Until the analysis has SUCCEEDED, the lists are empty
 * and {@code model} is null.
 *
 * @param baseSha the full base commit SHA
 * @param headSha the full head commit SHA
 * @param durationMillis how long the job's analysis took; null until it finishes
 * @param changedSymbols the changed symbols, by path, then line
 * @param recommendedTests the tests to run, strongest first
 * @param untested keys of changed methods no test reaches
 * @param impactedSymbols impacted symbols stored, on both sides
 * @param impactTruncated whether a traversal limit cut the impact
 * @param findings VERIFIED rule by rule, then INFERRED by severity
 * @param unknowns what the analysis couldn't check
 * @param warnings how the analysis degraded, as sentences
 * @param model how the model's risk analysis went; null until the analysis finishes
 */
public record AnalysisReportView(
        AnalysisStatus status,
        String baseSha,
        String headSha,
        @Nullable Long durationMillis,
        List<ChangedSymbol> changedSymbols,
        List<RecommendedTest> recommendedTests,
        List<String> untested,
        int impactedSymbols,
        boolean impactTruncated,
        List<Finding> findings,
        List<Unknown> unknowns,
        List<String> warnings,
        @Nullable ModelRun model) {

    public AnalysisReportView {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(baseSha, "baseSha");
        Objects.requireNonNull(headSha, "headSha");
        changedSymbols = List.copyOf(changedSymbols);
        recommendedTests = List.copyOf(recommendedTests);
        untested = List.copyOf(untested);
        findings = List.copyOf(findings);
        unknowns = List.copyOf(unknowns);
        warnings = List.copyOf(warnings);
    }

    /**
     * A changed symbol.
     *
     * @param previousKey for {@code SIGNATURE_CHANGED}, the key before the change; null otherwise
     * @param changeType {@code ADDED}, {@code MODIFIED}, {@code DELETED} or {@code SIGNATURE_CHANGED}
     * @param kind the symbol kind, e.g. {@code METHOD}
     * @param side {@code HEAD}, or {@code BASE} for a deleted symbol
     */
    public record ChangedSymbol(
            String symbolKey,
            @Nullable String previousKey,
            String changeType,
            String kind,
            String side,
            boolean test) {}

    /**
     * A test to run against head.
     *
     * @param testSymbolKey the test method, or the test class for granularity {@code CLASS}
     * @param granularity {@code METHOD}, or {@code CLASS} for every test method of the class
     * @param confidence {@code HIGH}, {@code MEDIUM} or {@code LOW}: the strongest reason's
     * @param reasons the kinds of its reasons, strongest first: {@code CHANGED_TEST}, {@code REACHES}, {@code
     *     NAMING_CONVENTION}
     */
    public record RecommendedTest(String testSymbolKey, String granularity, String confidence, List<String> reasons) {

        public RecommendedTest {
            reasons = List.copyOf(reasons);
        }
    }

    /**
     * A finding.
     *
     * @param basis {@code VERIFIED} or {@code INFERRED}
     * @param category e.g. {@code TEST_GAP}
     * @param severity {@code LOW}, {@code MEDIUM} or {@code HIGH}
     * @param confidence {@code LOW}, {@code MEDIUM} or {@code HIGH}
     * @param evidence {@code side:path:start-end} of each evidence range
     */
    public record Finding(
            String basis,
            String category,
            String severity,
            String confidence,
            String title,
            String rationale,
            List<String> evidence) {

        public Finding {
            evidence = List.copyOf(evidence);
        }
    }

    /**
     * Something the analysis couldn't check.
     *
     * @param kind e.g. {@code IMPACT_TRUNCATED}
     */
    public record Unknown(String kind, String detail) {}

    /**
     * How the model's risk analysis went.
     *
     * @param status {@code COMPLETED}, {@code SKIPPED} (no call) or {@code UNAVAILABLE}
     * @param model the model that answered; null when no call was made
     * @param inputTokens prompt tokens; null when unknown or no call was made
     * @param outputTokens generated tokens, likewise
     * @param millis wall time of the call and its repair; null when no call was made
     * @param cached whether the answer was replayed from the evaluation response cache
     */
    public record ModelRun(
            String status,
            @Nullable String model,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            @Nullable Long millis,
            boolean cached) {}
}
