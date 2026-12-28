package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.evaluation.internal.domain.ImpactDataset.Case;
import com.devmind.evaluation.internal.domain.ImpactReport.CaseReport;
import com.devmind.evaluation.internal.domain.ImpactReport.Summary;
import com.devmind.impact.AnalysisReportView;
import com.devmind.impact.AnalysisReportView.ChangedSymbol;
import com.devmind.impact.AnalysisReportView.Finding;
import com.devmind.impact.AnalysisReportView.ModelRun;
import com.devmind.impact.AnalysisReportView.RecommendedTest;
import com.devmind.impact.AnalysisStatus;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ImpactScorerTest {

    private static final String SERVICE = "com.x.Service#find(String)";
    private static final String BASE_TESTS = "com.x.AbstractServiceTests";
    private static final String JPA = "com.x.ServiceJpaTests";

    private static Case item(String id, String kind, boolean gap, String... expected) {
        return new Case(id, "a".repeat(40), kind, "p.patch", List.of(expected), "f.txt", null, gap);
    }

    private static AnalysisReportView report(
            List<String> changed,
            List<RecommendedTest> tests,
            List<String> untested,
            List<Finding> findings,
            @Nullable ModelRun model) {
        return new AnalysisReportView(
                AnalysisStatus.SUCCEEDED,
                "b".repeat(40),
                "a".repeat(40),
                1200L,
                changed.stream()
                        .map(key -> new ChangedSymbol(key, null, "MODIFIED", "METHOD", "HEAD", false))
                        .toList(),
                tests,
                untested,
                3,
                false,
                findings,
                List.of(new AnalysisReportView.Unknown("EXCLUDED_FILES", "2 files")),
                List.of(),
                model);
    }

    private static RecommendedTest test(String key, String confidence) {
        return new RecommendedTest(key, "METHOD", confidence, List.of("REACHES"));
    }

    private static Finding finding(String basis, String category) {
        return new Finding(basis, category, "LOW", "LOW", "t", "r", List.of("HEAD:A.java:1-2"));
    }

    @Test
    void scoresChangedSymbolsTestsAndConfidenceBuckets() {
        // Given: two failing tests in a subclass; one HIGH recommendation on the base covers one, a LOW one the other
        Case item = item("i01", "condition-flip", false, SERVICE);
        AnalysisReportView report = report(
                List.of(SERVICE, "com.x.Other#f()"),
                List.of(
                        test(BASE_TESTS + "#finds()", "HIGH"),
                        test(JPA + "#pages()", "LOW"),
                        test("com.x.Unrelated#t()", "MEDIUM")),
                List.of(),
                List.of(finding("VERIFIED", "BLAST_RADIUS")),
                new ModelRun("COMPLETED", "m", 100, 20, 900L, false));

        // When
        CaseReport scored = ImpactScorer.score(
                item, Set.of(JPA + "#finds", JPA + "#pages"), Map.of(JPA, Set.of(BASE_TESTS)), report);

        // Then
        assertThat(scored.changed().recall()).isEqualTo(1.0);
        assertThat(scored.changed().precision()).isEqualTo(0.5);
        assertThat(scored.extraSymbols()).containsExactly("com.x.Other#f()");
        assertThat(scored.tests().method().recall()).isEqualTo(1.0);
        assertThat(scored.tests().precision().precision()).isEqualTo(2.0 / 3);
        assertThat(scored.tests().classLevel().recall()).isEqualTo(1.0);
        assertThat(java.util.Objects.requireNonNull(
                                scored.tests().byConfidence().get("HIGH"))
                        .recall())
                .isEqualTo(0.5);
        assertThat(java.util.Objects.requireNonNull(
                                scored.tests().byConfidence().get("MEDIUM"))
                        .recall())
                .isEqualTo(0.5);
        assertThat(java.util.Objects.requireNonNull(
                                scored.tests().byConfidence().get("LOW"))
                        .recall())
                .isEqualTo(1.0);
        assertThat(scored.recommendedTests())
                .extracting(ImpactReport.RecommendedTestReport::hit)
                .containsExactly(true, true, false);
        assertThat(scored.missedTests()).isEmpty();
        assertThat(scored.testGapFlagged()).isFalse();
        assertThat(scored.unknowns()).containsExactly("EXCLUDED_FILES");
    }

    @Test
    void flagsATestGapFromUntestedMethodsOrATestGapFinding() {
        Case gap = item("i10", "untested-code", true, SERVICE);

        CaseReport byUntested = ImpactScorer.score(
                gap, Set.of(), Map.of(), report(List.of(SERVICE), List.of(), List.of(SERVICE), List.of(), null));
        CaseReport byFinding = ImpactScorer.score(
                gap,
                Set.of(),
                Map.of(),
                report(List.of(SERVICE), List.of(), List.of(), List.of(finding("VERIFIED", "TEST_GAP")), null));
        CaseReport neither = ImpactScorer.score(
                gap, Set.of(), Map.of(), report(List.of(SERVICE), List.of(), List.of(), List.of(), null));

        assertThat(byUntested.testGapFlagged()).isTrue();
        assertThat(byFinding.testGapFlagged()).isTrue();
        assertThat(neither.testGapFlagged()).isFalse();
        assertThat(neither.tests().method().recall()).isNull(); // no failing test to recall
    }

    @Test
    void summarizesMicroAveragedOverCompletedCasesOnly() {
        // Given: two scored cases of different kinds and one that failed
        CaseReport first = ImpactScorer.score(
                item("i01", "condition-flip", false, SERVICE),
                Set.of("com.x.T#a", "com.x.T#b"),
                Map.of(),
                report(
                        List.of(SERVICE),
                        List.of(test("com.x.T#a()", "HIGH")),
                        List.of(),
                        List.of(finding("VERIFIED", "BLAST_RADIUS"), finding("INFERRED", "DATA_INTEGRITY")),
                        new ModelRun("COMPLETED", "m", 1000, 200, 900L, true)));
        CaseReport second = ImpactScorer.score(
                item("i10", "untested-code", true, "com.x.R#go()"),
                Set.of(),
                Map.of(),
                report(List.of("com.x.R#go()"), List.of(), List.of("com.x.R#go()"), List.of(), null));
        CaseReport failed = ImpactScorer.error(item("i02", "condition-flip", false, SERVICE), "FAILED", "boom");

        // When
        Summary summary = ImpactScorer.summarize(List.of(first, second, failed), new QaReport.Pricing(1.0, 2.0));

        // Then
        assertThat(summary.cases()).isEqualTo(3);
        assertThat(summary.completed()).isEqualTo(2);
        assertThat(summary.tests().method().recall()).isEqualTo(0.5);
        assertThat(summary.tests().precision().precision()).isEqualTo(1.0);
        assertThat(summary.changed().recall()).isEqualTo(1.0);
        assertThat(summary.testsByKind()).containsOnlyKeys("condition-flip", "untested-code");
        assertThat(summary.testGap().expected()).isEqualTo(1);
        assertThat(summary.testGap().flaggedWhenExpected()).isEqualTo(1);
        assertThat(summary.testGap().flaggedOtherwise()).isZero();
        assertThat(summary.verifiedFindings()).isEqualTo(1);
        assertThat(summary.inferredFindings()).isEqualTo(1);
        assertThat(summary.inputTokens()).isEqualTo(1000);
        assertThat(summary.outputTokens()).isEqualTo(200);
        assertThat(summary.cachedCalls()).isEqualTo(1);
        assertThat(summary.estimatedCostUsd()).isCloseTo(0.0014, org.assertj.core.data.Offset.offset(1e-12));
        assertThat(summary.meanMillis()).isEqualTo(1200L);
        assertThat(ImpactMarkdownReport.render(new ImpactReport(
                        new ImpactReport.Header(
                                "c0ffee",
                                false,
                                java.time.Instant.EPOCH,
                                "IMPACT",
                                "impact",
                                "d.yaml",
                                2,
                                "0".repeat(64),
                                "fixture",
                                "b".repeat(40),
                                "m",
                                new QaReport.Pricing(0, 0),
                                false),
                        summary,
                        List.of(first, second, failed))))
                .contains("| Test recall (method) | 50.0% | 1 of 2 failing tests |")
                .contains("Failing test not recommended: `com.x.T#b`")
                .contains("Not scored: boom");
    }

    @Test
    void anUnfinishedAnalysisIsNotScored() {
        AnalysisReportView running = new AnalysisReportView(
                AnalysisStatus.FAILED,
                "b".repeat(40),
                "a".repeat(40),
                null,
                List.of(),
                List.of(),
                List.of(),
                0,
                false,
                List.of(),
                List.of(),
                List.of(),
                null);

        CaseReport scored = ImpactScorer.score(item("i01", "k", false, SERVICE), Set.of("a#b"), Map.of(), running);

        assertThat(scored.status()).isEqualTo("FAILED");
        assertThat(scored.error()).contains("FAILED");
    }
}
