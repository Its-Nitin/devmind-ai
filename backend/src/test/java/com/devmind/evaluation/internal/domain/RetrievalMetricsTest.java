package com.devmind.evaluation.internal.domain;

import static com.devmind.retrieval.RetrieverName.LEXICAL;
import static com.devmind.retrieval.RetrieverName.VECTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.QuestionScorer.Score;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Latency;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Metrics;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Summary;
import com.devmind.evaluation.internal.domain.RetrievalReport.EvidenceSignals;
import com.devmind.evaluation.internal.domain.RetrievalReport.QuestionReport;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.FusedCandidate;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Scoring and metric math on a synthetic run (M3 step 5). */
class RetrievalMetricsTest {

    private static final Expected A = new Expected("A.java", "A#a()", "1-5");
    private static final Expected B = new Expected("B.java", "B#b()", "1-5");

    @Test
    void scoresTheFirstHitEachExpectedItemsBestRankAndWhetherEvidenceHasIt() {
        // Given: A at fused rank 3, B at rank 12; only A was packed
        List<FusedCandidate> candidates = candidates(3, "A.java", 12, "B.java", 20);
        Question question = question("q1", "cross_file_trace", false, A, B);
        List<Evidence> evidence = List.of(evidence("E1", "Z.java"), evidence("E2", "A.java"));

        // When
        Score score = QuestionScorer.score(question, candidates, evidence);

        // Then
        assertThat(score.firstHitRank()).isEqualTo(3);
        assertThat(score.expected())
                .extracting(QuestionScorer.ExpectedResult::bestRank)
                .containsExactly(3, 12);
        assertThat(score.expected())
                .extracting(QuestionScorer.ExpectedResult::evidenceId)
                .containsExactly("E2", null);
        assertThat(score.expected().getFirst().retrieverRanks()).containsEntry(LEXICAL, 3);
        assertThat(score.hitAt(3)).isTrue();
        assertThat(score.hitAt(2)).isFalse();
        assertThat(score.allAt(10)).isFalse();
        assertThat(score.allAt(12)).isTrue();
        assertThat(score.reciprocalRank()).isCloseTo(1.0 / 3, within(1e-12));
        assertThat(score.inEvidence()).isTrue();
    }

    @Test
    void scoresAMissAsZero() {
        // When
        Score score = QuestionScorer.score(question("q1", "explanation", false, A), candidates(30), List.of());

        // Then
        assertThat(score.firstHitRank()).isNull();
        assertThat(score.expected().getFirst().bestRank()).isNull();
        assertThat(score.expected().getFirst().retrieverRanks()).isEmpty();
        assertThat(score.reciprocalRank()).isZero();
        assertThat(score.inEvidence()).isFalse();
    }

    @Test
    void computesRecallFullRecallAndMrrWithCounts() {
        // Given: hits at ranks 1, 4, 7 and a miss
        List<Score> scores = List.of(
                QuestionScorer.score(question("q1", "explanation", false, A), candidates(1, "A.java", 30), List.of()),
                QuestionScorer.score(question("q2", "explanation", false, A), candidates(4, "A.java", 30), List.of()),
                QuestionScorer.score(
                        question("q3", "explanation", false, A, B),
                        candidates(7, "A.java", 15, "B.java", 30),
                        List.of(evidence("E1", "A.java"))),
                QuestionScorer.score(question("q4", "explanation", false, A), candidates(30), List.of()));

        // When
        Metrics metrics = RetrievalMetrics.metrics(scores);

        // Then
        assertThat(metrics.questions()).isEqualTo(4);
        assertThat(metrics.recallAt5()).isEqualTo(new Rate(2, 4));
        assertThat(metrics.recallAt10()).isEqualTo(new Rate(3, 4));
        assertThat(metrics.fullRecallAt10()).isEqualTo(new Rate(2, 4)); // q3's B is at 15
        assertThat(metrics.mrr()).isCloseTo((1 + 1.0 / 4 + 1.0 / 7 + 0) / 4, within(1e-12));
        assertThat(metrics.evidenceRecall()).isEqualTo(new Rate(1, 4));
        assertThat(metrics.recallAt10().toString()).isEqualTo("3/4");
        assertThat(metrics.recallAt10().value()).isEqualTo(0.75);
    }

    @Test
    void summarizesPerCategoryInCategoryOrderAndLeavesAbstentionOut() {
        // Given
        List<QuestionReport> questions = List.of(
                report(question("q1", "explanation", false, A), candidates(1, "A.java", 30), 40, true),
                report(question("q2", "symbol_lookup", false, A), candidates(30), 10, true),
                report(question("q3", "abstention", true), candidates(30), 20, true),
                report(question("q4", "symbol_lookup", false, A), candidates(2, "A.java", 30), 30, false));

        // When
        Summary summary = RetrievalMetrics.summarize(questions);

        // Then
        assertThat(summary.overall().questions()).isEqualTo(3);
        assertThat(summary.overall().recallAt5()).isEqualTo(new Rate(2, 3));
        assertThat(summary.byCategory()).containsOnlyKeys("symbol_lookup", "explanation");
        assertThat(summary.byCategory().keySet()).containsExactly("symbol_lookup", "explanation");
        assertThat(java.util.Objects.requireNonNull(summary.byCategory().get("symbol_lookup"))
                        .recallAt5())
                .isEqualTo(new Rate(1, 2));
        assertThat(summary.abstentionQuestions()).isEqualTo(1);
        assertThat(summary.incompleteQuestions()).isEqualTo(1);
        assertThat(summary.latency()).isEqualTo(new Latency(20, 40, 40));
    }

    @Test
    void takesNearestRankPercentiles() {
        long[] millis = new long[20];
        for (int i = 0; i < 20; i++) {
            millis[i] = (i + 1) * 10L;
        }

        assertThat(RetrievalMetrics.latency(millis)).isEqualTo(new Latency(100, 190, 200));
        assertThat(RetrievalMetrics.latency(new long[] {7})).isEqualTo(new Latency(7, 7, 7));
        assertThat(RetrievalMetrics.latency(new long[0])).isEqualTo(new Latency(0, 0, 0));
    }

    /**
     * {@code total} candidates of {@code Z.java}, except the given 1-based positions, which get the given paths; all at
     * lines 1-5 with symbols named after their files.
     */
    static List<FusedCandidate> candidates(Object... positionsAndPathsThenTotal) {
        int total = (Integer) positionsAndPathsThenTotal[positionsAndPathsThenTotal.length - 1];
        List<FusedCandidate> candidates = new ArrayList<>();
        for (int rank = 1; rank <= total; rank++) {
            String path = "Z.java";
            for (int i = 0; i + 1 < positionsAndPathsThenTotal.length; i += 2) {
                if ((Integer) positionsAndPathsThenTotal[i] == rank) {
                    path = (String) positionsAndPathsThenTotal[i + 1];
                }
            }
            String type = path.substring(0, path.indexOf('.'));
            Map<RetrieverName, Integer> ranks = Map.of(LEXICAL, rank, VECTOR, rank + 1);
            candidates.add(new FusedCandidate(
                    rank,
                    path,
                    "org." + type + "#" + type.toLowerCase(java.util.Locale.ROOT) + "()",
                    1,
                    5,
                    1.0 / rank,
                    ranks));
        }
        return candidates;
    }

    static Question question(String id, String category, boolean mustAbstain, Expected... expected) {
        return new Question(id, category, "dev", null, "?", List.of(expected), mustAbstain, null);
    }

    @Test
    void readsTheBestVectorSimilarityAndAnyExactSymbolHitOfThePackedEvidence() {
        // Given
        List<Evidence> evidence = List.of(
                new Evidence("E1", List.of(1L), "a", null, 1, 5, "a", "x", 0.1, Map.of(), 0.4, false),
                new Evidence("E2", List.of(2L), "b", null, 1, 5, "b", "x", 0.1, Map.of(), null, true),
                new Evidence("E3", List.of(3L), "c", null, 1, 5, "c", "x", 0.1, Map.of(), 0.7, false));

        // When / Then
        assertThat(EvidenceSignals.of(evidence)).isEqualTo(new EvidenceSignals(0.7, true));
        assertThat(EvidenceSignals.of(List.of())).isEqualTo(new EvidenceSignals(null, false));
    }

    private static Evidence evidence(String id, String path) {
        return new Evidence(id, List.of(1L), path, null, 1, 5, path, "x", 0.1, Map.of(), null, false);
    }

    private static QuestionReport report(
            Question question, List<FusedCandidate> candidates, long millis, boolean complete) {
        Score score = QuestionScorer.score(question, candidates, List.of());
        RetrieverRun run = new RetrieverRun(
                LEXICAL, complete ? RetrieverRun.Status.OK : RetrieverRun.Status.TIMED_OUT, 0, null, millis, null);
        return new QuestionReport(
                question.id(),
                question.category(),
                "dev",
                "0".repeat(40),
                "?",
                question.mustAbstain(),
                !question.mustAbstain() && score.hitAt(10),
                score,
                List.of(),
                null,
                List.of(run),
                new EvidenceSignals(null, false),
                millis);
    }
}
