package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.ImpactDataset.Case;
import com.devmind.evaluation.internal.domain.ImpactReport.CaseReport;
import com.devmind.evaluation.internal.domain.ImpactReport.FindingReport;
import com.devmind.evaluation.internal.domain.ImpactReport.ModelReport;
import com.devmind.evaluation.internal.domain.ImpactReport.RecommendedTestReport;
import com.devmind.evaluation.internal.domain.ImpactReport.Score;
import com.devmind.evaluation.internal.domain.ImpactReport.Summary;
import com.devmind.evaluation.internal.domain.ImpactReport.TestGapScore;
import com.devmind.evaluation.internal.domain.ImpactReport.TestScore;
import com.devmind.evaluation.internal.domain.TestMatcher.Match;
import com.devmind.evaluation.internal.domain.TestMatcher.Recommendation;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Scores an analysis against its case's ground truth, and sums the cases (M5 step 12). Rules are fixed before the
 * first run, and none is specific to a patch (M5 pitfalls: no overfitting).
 *
 * <ul>
 *   <li>Changed symbols: the reported keys (head key for a SIGNATURE_CHANGED symbol) against {@code
 *       expectedChangedSymbols}.
 *   <li>Tests: {@link TestMatcher}; recall at method level, a class-level recommendation covering every method of
 *       its class, plus class-level recall and recall by confidence (at least HIGH, at least MEDIUM, all).
 *   <li>Test gap: flagged when a changed method is reported as untested, or there's a TEST_GAP finding.
 * </ul>
 */
public final class ImpactScorer {

    /** Confidence buckets, from the strictest; a bucket holds its confidence and every higher one. */
    public static final List<String> CONFIDENCES = List.of("HIGH", "MEDIUM", "LOW");

    private ImpactScorer() {}

    /**
     * Scores a finished analysis of {@code item}.
     *
     * @param failing the recorded failing tests
     * @param superclasses for each failing test class, the classes it extends in the head revision
     */
    public static CaseReport score(
            Case item, Set<String> failing, Map<String, Set<String>> superclasses, AnalysisReportView report) {
        if (report.status() != AnalysisStatus.SUCCEEDED) {
            return error(item, report.status().name(), "the analysis ended " + report.status());
        }
        Set<String> expected = new LinkedHashSet<>(item.expectedChangedSymbols());
        Set<String> predicted = new LinkedHashSet<>();
        report.changedSymbols().forEach(symbol -> predicted.add(symbol.symbolKey()));
        List<String> missedSymbols =
                expected.stream().filter(key -> !predicted.contains(key)).toList();
        List<String> extraSymbols =
                predicted.stream().filter(key -> !expected.contains(key)).toList();
        Score changed = Score.of(expected.size(), predicted.size(), expected.size() - missedSymbols.size());

        List<Recommendation> recommendations = report.recommendedTests().stream()
                .map(test ->
                        new Recommendation(test.testSymbolKey(), "CLASS".equals(test.granularity()), test.confidence()))
                .toList();
        Match match = TestMatcher.match(recommendations, failing, superclasses);
        Map<String, Score> byConfidence = new LinkedHashMap<>();
        for (int i = 0; i < CONFIDENCES.size(); i++) {
            Set<String> allowed = Set.copyOf(CONFIDENCES.subList(0, i + 1));
            List<Recommendation> atLeast = recommendations.stream()
                    .filter(recommendation -> allowed.contains(recommendation.confidence()))
                    .toList();
            Match bucket = TestMatcher.match(atLeast, failing, superclasses);
            byConfidence.put(
                    CONFIDENCES.get(i),
                    Score.of(
                            failing.size(),
                            atLeast.size(),
                            bucket.coveredFailing().size()));
        }
        TestScore tests = new TestScore(
                Score.of(
                        failing.size(),
                        recommendations.size(),
                        match.coveredFailing().size()),
                Score.of(0, recommendations.size(), match.hits().size()),
                Score.of(
                        match.failingClasses().size(), 0, match.coveredClasses().size()),
                byConfidence);
        List<String> missedTests = new TreeSet<>(failing)
                .stream().filter(test -> !match.coveredFailing().contains(test)).toList();
        Set<Recommendation> hits = Set.copyOf(match.hits());
        List<RecommendedTestReport> listed = new ArrayList<>();
        for (int i = 0; i < report.recommendedTests().size(); i++) {
            AnalysisReportView.RecommendedTest test = report.recommendedTests().get(i);
            listed.add(new RecommendedTestReport(
                    test.testSymbolKey(),
                    test.granularity(),
                    test.confidence(),
                    test.reasons(),
                    hits.contains(recommendations.get(i))));
        }

        boolean gapFlagged = !report.untested().isEmpty()
                || report.findings().stream().anyMatch(finding -> "TEST_GAP".equals(finding.category()));
        List<FindingReport> findings = new ArrayList<>();
        for (int i = 0; i < report.findings().size(); i++) {
            AnalysisReportView.Finding finding = report.findings().get(i);
            findings.add(new FindingReport(
                    i + 1,
                    finding.basis(),
                    finding.category(),
                    finding.severity(),
                    finding.confidence(),
                    finding.title()));
        }
        AnalysisReportView.ModelRun run = report.model();
        ModelReport model = run == null
                ? null
                : new ModelReport(
                        run.status(), run.model(), run.inputTokens(), run.outputTokens(), run.millis(), run.cached());
        return new CaseReport(
                item.id(),
                item.kind(),
                item.headCommit(),
                report.status().name(),
                null,
                changed,
                missedSymbols,
                extraSymbols,
                tests,
                missedTests,
                listed,
                item.testGapExpected(),
                gapFlagged,
                findings,
                report.unknowns().stream().map(AnalysisReportView.Unknown::kind).toList(),
                report.durationMillis(),
                model);
    }

    /** A case whose analysis couldn't be run, didn't finish, or failed. It counts in no metric. */
    public static CaseReport error(Case item, String status, String error) {
        TestScore none = new TestScore(Score.ZERO, Score.ZERO, Score.ZERO, Map.of());
        return new CaseReport(
                item.id(),
                item.kind(),
                item.headCommit(),
                status,
                error,
                Score.ZERO,
                item.expectedChangedSymbols(),
                List.of(),
                none,
                List.of(),
                List.of(),
                item.testGapExpected(),
                false,
                List.of(),
                List.of(),
                null,
                null);
    }

    /** Sums the cases that SUCCEEDED, in report order. */
    public static Summary summarize(List<CaseReport> cases, QaReport.Pricing pricing) {
        List<CaseReport> done = cases.stream().filter(ImpactScorer::succeeded).toList();
        Score changed = Score.ZERO;
        int verified = 0;
        int inferred = 0;
        long inputTokens = 0;
        long outputTokens = 0;
        int cached = 0;
        long totalMillis = 0;
        long maxMillis = 0;
        int timed = 0;
        int gapExpected = 0;
        int gapCaught = 0;
        int gapFalse = 0;
        Map<String, List<TestScore>> byKind = new LinkedHashMap<>();
        for (CaseReport item : done) {
            changed = changed.plus(item.changed());
            byKind.computeIfAbsent(item.kind(), kind -> new ArrayList<>()).add(item.tests());
            for (FindingReport finding : item.findings()) {
                if ("VERIFIED".equals(finding.basis())) {
                    verified++;
                } else {
                    inferred++;
                }
            }
            ModelReport model = item.model();
            if (model != null) {
                inputTokens += model.inputTokens() == null ? 0 : model.inputTokens();
                outputTokens += model.outputTokens() == null ? 0 : model.outputTokens();
                cached += model.cached() ? 1 : 0;
            }
            Long millis = item.durationMillis();
            if (millis != null) {
                totalMillis += millis;
                maxMillis = Math.max(maxMillis, millis);
                timed++;
            }
            if (item.testGapExpected()) {
                gapExpected++;
                gapCaught += item.testGapFlagged() ? 1 : 0;
            } else {
                gapFalse += item.testGapFlagged() ? 1 : 0;
            }
        }
        Map<String, TestScore> testsByKind = new LinkedHashMap<>();
        byKind.forEach((kind, scores) -> testsByKind.put(kind, sum(scores)));
        double cost = inputTokens * pricing.inputPerMillion() / 1_000_000.0
                + outputTokens * pricing.outputPerMillion() / 1_000_000.0;
        return new Summary(
                cases.size(),
                done.size(),
                changed,
                sum(done.stream().map(CaseReport::tests).toList()),
                testsByKind,
                new TestGapScore(gapExpected, gapCaught, gapFalse, done.size() - gapExpected),
                verified,
                inferred,
                timed == 0 ? null : totalMillis / timed,
                timed == 0 ? null : maxMillis,
                inputTokens,
                outputTokens,
                cached,
                cost);
    }

    private static boolean succeeded(CaseReport item) {
        return AnalysisStatus.SUCCEEDED.name().equals(item.status());
    }

    private static TestScore sum(List<TestScore> scores) {
        Score method = Score.ZERO;
        Score precision = Score.ZERO;
        Score classLevel = Score.ZERO;
        Map<String, Score> byConfidence = new LinkedHashMap<>();
        CONFIDENCES.forEach(confidence -> byConfidence.put(confidence, Score.ZERO));
        for (TestScore score : scores) {
            method = method.plus(score.method());
            precision = precision.plus(score.precision());
            classLevel = classLevel.plus(score.classLevel());
            score.byConfidence().forEach((confidence, bucket) -> byConfidence.merge(confidence, bucket, Score::plus));
        }
        return new TestScore(method, precision, classLevel, byConfidence);
    }
}
