package com.devmind.evaluation.internal.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * An impact evaluation report (M5 step 12, ADR-0011): what the run was, the metrics, and each case's analysis scored
 * against its ground truth. Written as JSON and Markdown under {@code evaluation/reports}, with a review file for the
 * findings. A ratio is null when it has nothing to divide by, e.g. recall of a case with no failing test.
 */
public record ImpactReport(Header header, Summary summary, List<CaseReport> cases) {

    public ImpactReport {
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(summary, "summary");
        cases = List.copyOf(cases);
    }

    /**
     * What the run was: enough to reproduce it.
     *
     * @param devmindCommit HEAD of the DevMind checkout; {@code unknown} outside a Git checkout
     * @param devmindDirty whether that checkout had uncommitted changes
     * @param chatModel the model of the first analysis that called one; null if none did
     * @param complete false if some case's analysis failed or didn't finish
     */
    public record Header(
            String devmindCommit,
            boolean devmindDirty,
            Instant createdAt,
            String mode,
            String configName,
            String dataset,
            int datasetVersion,
            String datasetSha256,
            String target,
            String baseRevision,
            @Nullable String chatModel,
            QaReport.Pricing pricing,
            boolean complete) {}

    /**
     * Precision and recall of a set against the expected one.
     *
     * @param expected how many were expected
     * @param predicted how many were reported
     * @param matched how many reported ones were expected
     */
    public record Score(
            int expected,
            int predicted,
            int matched,
            @Nullable Double precision,
            @Nullable Double recall) {

        public static final Score ZERO = of(0, 0, 0);

        /** A score; precision is matched ÷ predicted and recall matched ÷ expected, null when dividing by 0. */
        public static Score of(int expected, int predicted, int matched) {
            return new Score(expected, predicted, matched, ratio(matched, predicted), ratio(matched, expected));
        }

        /** The sum of two scores, for micro-averages. */
        public Score plus(Score other) {
            return of(expected + other.expected, predicted + other.predicted, matched + other.matched);
        }
    }

    /** {@code numerator ÷ denominator}, or null when the denominator is 0. */
    public static @Nullable Double ratio(int numerator, int denominator) {
        return denominator == 0 ? null : (double) numerator / denominator;
    }

    /**
     * The test metrics of a case, or summed over cases.
     *
     * @param method failing tests (expected) against recommendations (predicted): matched is the failing tests some
     *     recommendation covers, so recall is method-level test recall
     * @param precision recommendations (predicted) that cover a failing test (matched); its expected is unused and 0.
     *     A lower bound (ADR-0011): a recommended test that didn't fail may still be affected
     * @param classLevel failing test classes (expected), and those some recommendation's class is or extends
     *     (matched); predicted is unused and 0
     * @param byConfidence method-level recall using only recommendations of at least that confidence, keyed HIGH,
     *     MEDIUM, LOW (LOW is all of them)
     */
    public record TestScore(Score method, Score precision, Score classLevel, Map<String, Score> byConfidence) {

        public TestScore {
            byConfidence = Collections.unmodifiableMap(new LinkedHashMap<>(byConfidence));
        }
    }

    /**
     * A recommended test as the report lists it.
     *
     * @param hit whether it covers a failing test
     */
    public record RecommendedTestReport(
            String testSymbolKey, String granularity, String confidence, List<String> reasons, boolean hit) {

        public RecommendedTestReport {
            reasons = List.copyOf(reasons);
        }
    }

    /**
     * A finding as the report lists it; the review file refers to it by case ID and {@code index}.
     *
     * @param index its position in the analysis's findings, from 1
     */
    public record FindingReport(
            int index, String basis, String category, String severity, String confidence, String title) {}

    /**
     * How the analysis used the model.
     *
     * @param status {@code COMPLETED}, {@code SKIPPED} or {@code UNAVAILABLE}
     */
    public record ModelReport(
            String status,
            @Nullable String model,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            @Nullable Long millis,
            boolean cached) {}

    /**
     * One case.
     *
     * @param status the analysis's status, or {@code ERROR} if it couldn't be run
     * @param error why it couldn't be run or read; null otherwise
     * @param changed changed symbols: expected keys against reported ones
     * @param missedSymbols expected changed symbols the analysis didn't report
     * @param extraSymbols reported changed symbols the dataset doesn't expect
     * @param missedTests failing tests no recommendation covers
     * @param testGapExpected whether the dataset expects no test to reach the change
     * @param testGapFlagged whether the analysis flagged a gap: a changed method no test reaches, or a TEST_GAP finding
     * @param unknowns the kinds of the analysis's unknowns
     * @param durationMillis how long the analysis's job took; null if it didn't finish
     * @param model null if the analysis didn't finish
     */
    public record CaseReport(
            String id,
            String kind,
            String headCommit,
            String status,
            @Nullable String error,
            Score changed,
            List<String> missedSymbols,
            List<String> extraSymbols,
            TestScore tests,
            List<String> missedTests,
            List<RecommendedTestReport> recommendedTests,
            boolean testGapExpected,
            boolean testGapFlagged,
            List<FindingReport> findings,
            List<String> unknowns,
            @Nullable Long durationMillis,
            @Nullable ModelReport model) {

        public CaseReport {
            missedSymbols = List.copyOf(missedSymbols);
            extraSymbols = List.copyOf(extraSymbols);
            missedTests = List.copyOf(missedTests);
            recommendedTests = List.copyOf(recommendedTests);
            findings = List.copyOf(findings);
            unknowns = List.copyOf(unknowns);
        }
    }

    /**
     * Test-gap detection on the cases that expect a gap, and false alarms on the others.
     *
     * @param expected cases that expect a gap
     * @param flaggedWhenExpected of those, the ones the analysis flagged
     * @param flaggedOtherwise cases that don't expect a gap but were flagged
     * @param others cases that don't expect a gap
     */
    public record TestGapScore(int expected, int flaggedWhenExpected, int flaggedOtherwise, int others) {}

    /**
     * The run's metrics, micro-averaged over the cases that completed.
     *
     * @param completed cases whose analysis SUCCEEDED
     * @param changed changed-symbol precision and recall
     * @param tests test recall, precision, class-level recall and recall by confidence
     * @param testsByKind the test scores per case kind
     * @param verifiedFindings VERIFIED findings over all cases
     * @param inferredFindings INFERRED findings over all cases
     * @param meanMillis mean analysis duration; null if none completed
     * @param maxMillis the longest; null if none completed
     * @param inputTokens prompt tokens over all model calls (cached replays count their original call)
     * @param outputTokens generated tokens, likewise
     * @param cachedCalls model answers replayed from the cache
     * @param estimatedCostUsd tokens at the header's pricing
     */
    public record Summary(
            int cases,
            int completed,
            Score changed,
            TestScore tests,
            Map<String, TestScore> testsByKind,
            TestGapScore testGap,
            int verifiedFindings,
            int inferredFindings,
            @Nullable Long meanMillis,
            @Nullable Long maxMillis,
            long inputTokens,
            long outputTokens,
            int cachedCalls,
            double estimatedCostUsd) {

        public Summary {
            testsByKind = Collections.unmodifiableMap(new LinkedHashMap<>(testsByKind));
        }
    }
}
