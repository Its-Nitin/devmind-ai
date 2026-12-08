package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.evaluation.internal.domain.ReviewFile.CitationReview;
import com.devmind.evaluation.internal.domain.ReviewFile.Review;
import com.devmind.evaluation.internal.domain.ReviewSummary.ReviewInvalidException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** The manual QA metrics from a review file (M4 step 8). */
class ReviewSummaryTest {

    static final Map<String, Set<String>> CITATIONS =
            Map.of("q001", Set.of("E1", "E2"), "q002", Set.of("E3"), "q003", Set.of("E1"));

    @Test
    void averagesReviewedScoresAndCountsCitationSupport() {
        // Given: two reviewed answers and one not yet reviewed
        ReviewFile file = new ReviewFile(
                "r.json",
                List.of(
                        review("q001", 2, 1, 0, support("E1", true), support("E2", false)),
                        review("q002", 1, 2, 2, support("E3", true)),
                        review("q003", null, null, null, support("E1", null))));

        // When
        ReviewSummary.Summary summary = ReviewSummary.summarize(file, CITATIONS);

        // Then
        assertThat(summary.entries()).isEqualTo(3);
        assertThat(summary.reviewed()).isEqualTo(2);
        assertThat(summary.meanFactual()).isEqualTo(1.5);
        assertThat(summary.meanComplete()).isEqualTo(1.5);
        assertThat(summary.fullyCorrect()).isEqualTo(new Rate(1, 2));
        assertThat(summary.unsupportedClaimsPerAnswer()).isEqualTo(1.0);
        assertThat(summary.citationSupport()).as("unjudged citations left out").isEqualTo(new Rate(2, 3));

        // And: the Markdown lists every entry
        String md = ReviewSummary.render(summary, file);
        assertThat(md).contains("| Answers reviewed | 2 of 3 |").contains("| q003 | – | – | – | 0/0 |  |");
    }

    @Test
    void anEmptyReviewSummarizesToZeros() {
        ReviewSummary.Summary summary = ReviewSummary.summarize(new ReviewFile("r.json", List.of()), CITATIONS);

        assertThat(summary.reviewed()).isZero();
        assertThat(summary.meanFactual()).isZero();
        assertThat(summary.citationSupport()).isEqualTo(new Rate(0, 0));
    }

    @Test
    void listsEveryProblemWithTheFile() {
        ReviewFile file = new ReviewFile(
                "r.json",
                List.of(
                        review("q001", 3, -1, -2, support("E9", true)),
                        review("q001", 1, 1, 0),
                        review("q404", 1, 1, 0)));

        assertThatThrownBy(() -> ReviewSummary.summarize(file, CITATIONS))
                .isInstanceOf(ReviewInvalidException.class)
                .hasMessageContaining("q001: factual must be 0, 1 or 2")
                .hasMessageContaining("q001: complete must be 0, 1 or 2")
                .hasMessageContaining("q001: unsupportedClaims can't be negative")
                .hasMessageContaining("q001: the answer doesn't cite E9")
                .hasMessageContaining("q001: reviewed twice")
                .hasMessageContaining("q404: not a question of the report");
    }

    private static Review review(
            String id,
            @Nullable Integer factual,
            @Nullable Integer complete,
            @Nullable Integer unsupported,
            CitationReview... citations) {
        return new Review(id, null, null, null, factual, complete, unsupported, List.of(citations), "");
    }

    private static CitationReview support(String id, @Nullable Boolean supports) {
        return new CitationReview(id, null, supports);
    }
}
