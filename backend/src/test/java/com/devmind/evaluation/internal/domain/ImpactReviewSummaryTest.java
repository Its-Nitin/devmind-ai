package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.domain.ImpactReviewFile.Review;
import com.devmind.evaluation.internal.domain.ImpactReviewSummary.Summary;
import com.devmind.impact.AnalysisReportView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ImpactReviewSummaryTest {

    private static Review review(
            String caseId, int index, String basis, @Nullable Boolean actionable, @Nullable Boolean relevant) {
        return new Review(caseId, index, basis, null, null, null, null, null, actionable, relevant, "");
    }

    @Test
    void writesASkeletonWithEveryFindingInOrder() {
        Map<String, List<AnalysisReportView.Finding>> findings = new LinkedHashMap<>();
        findings.put(
                "i01",
                List.of(
                        new AnalysisReportView.Finding("VERIFIED", "TEST_GAP", "LOW", "HIGH", "a", "ra", List.of()),
                        new AnalysisReportView.Finding(
                                "INFERRED", "DATA_INTEGRITY", "MEDIUM", "LOW", "b", "rb", List.of("HEAD:A:1-2"))));
        findings.put("i02", List.of());

        ImpactReviewFile skeleton = ImpactReviewFile.skeleton("r.json", findings);

        assertThat(skeleton.report()).isEqualTo("r.json");
        assertThat(skeleton.reviews())
                .extracting(Review::caseId, Review::index, Review::basis, Review::reviewed)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("i01", 1, "VERIFIED", false),
                        org.assertj.core.groups.Tuple.tuple("i01", 2, "INFERRED", false));
        assertThat(skeleton.reviews().get(1).rationale()).isEqualTo("rb");
    }

    @Test
    void computesPrecisionPerBasisOverReviewedFindings() {
        ImpactReviewFile review = new ImpactReviewFile(
                "r.json",
                List.of(
                        review("i01", 1, "VERIFIED", true, true),
                        review("i01", 2, "INFERRED", true, false),
                        review("i02", 1, "INFERRED", true, true),
                        review("i02", 2, "INFERRED", null, null)));

        Summary summary = ImpactReviewSummary.summarize(
                review, Map.of("i01#1", "VERIFIED", "i01#2", "INFERRED", "i02#1", "INFERRED", "i02#2", "INFERRED"));

        assertThat(java.util.Objects.requireNonNull(summary.byBasis().get("VERIFIED"))
                        .precision())
                .isEqualTo(1.0);
        ImpactReviewSummary.BasisScore inferred =
                java.util.Objects.requireNonNull(summary.byBasis().get("INFERRED"));
        assertThat(inferred.findings()).isEqualTo(3);
        assertThat(inferred.reviewed()).isEqualTo(2);
        assertThat(inferred.useful()).isEqualTo(1);
        assertThat(inferred.precision()).isEqualTo(0.5);
        assertThat(ImpactReviewSummary.render(summary)).contains("| INFERRED | 3 | 2 | 2 | 1 | 50.0% |");
    }

    @Test
    void refusesAReviewThatDoesNotFitTheReport() {
        ImpactReviewFile review = new ImpactReviewFile(
                "r.json",
                List.of(
                        review("i01", 1, "INFERRED", true, true),
                        review("i09", 1, "VERIFIED", true, true),
                        review("i01", 1, "INFERRED", true, true)));

        assertThatThrownBy(() -> ImpactReviewSummary.summarize(review, Map.of("i01#1", "VERIFIED")))
                .isInstanceOf(ImpactReviewSummary.ReviewInvalidException.class)
                .hasMessageContaining("i01#1: the report's finding is VERIFIED, not INFERRED")
                .hasMessageContaining("i09#1: the report has no such finding")
                .hasMessageContaining("i01#1: reviewed twice");
    }
}
