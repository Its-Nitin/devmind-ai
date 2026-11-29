package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.QuestionScorer.Score;
import com.devmind.evaluation.internal.domain.RetrievalReport.QuestionReport;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Retrieval metrics over scored questions (M3 step 5). Questions that must abstain have no expected evidence, so they
 * are left out of every metric and only counted. Every rate carries its counts, so a report reads {@code 7/10}, not
 * just {@code 0.70}.
 */
public final class RetrievalMetrics {

    private RetrievalMetrics() {}

    /** {@code hits} of {@code total} questions. */
    public record Rate(int hits, int total) {

        /** {@code hits / total}, or 0 without questions. */
        public double value() {
            return total == 0 ? 0 : (double) hits / total;
        }

        @Override
        public String toString() {
            return hits + "/" + total;
        }
    }

    /**
     * Metrics of a set of questions.
     *
     * @param recallAt5 questions with an expected item in the top 5
     * @param recallAt10 questions with an expected item in the top 10
     * @param fullRecallAt10 questions with every expected item in the top 10 (cross-file traces need all of them)
     * @param mrr mean of {@code 1 / rank} of the first expected item in the fused ranking, 0 when it's absent
     * @param evidenceRecall questions whose packed evidence has an expected item: what a model would be shown
     */
    public record Metrics(
            int questions, Rate recallAt5, Rate recallAt10, Rate fullRecallAt10, double mrr, Rate evidenceRecall) {}

    /**
     * Retrieval latency over every question run, abstention questions included.
     *
     * @param p50Millis median, nearest rank
     * @param p95Millis 95th percentile, nearest rank
     */
    public record Latency(long p50Millis, long p95Millis, long maxMillis) {}

    /**
     * The summary of a run.
     *
     * @param byCategory per category with scored questions, in {@link DatasetValidator#CATEGORIES} order
     * @param abstentionQuestions questions run but not scored, because they must abstain
     * @param incompleteQuestions questions on which a retriever failed or timed out
     */
    public record Summary(
            Metrics overall,
            Map<String, Metrics> byCategory,
            int abstentionQuestions,
            int incompleteQuestions,
            Latency latency) {

        public Summary {
            byCategory = Collections.unmodifiableMap(new LinkedHashMap<>(byCategory));
        }
    }

    /** Summarizes the questions of a run. */
    public static Summary summarize(List<QuestionReport> questions) {
        List<QuestionReport> scored =
                questions.stream().filter(question -> !question.mustAbstain()).toList();
        Map<String, Metrics> byCategory = new LinkedHashMap<>();
        for (String category : DatasetValidator.CATEGORIES) {
            List<Score> inCategory = scored.stream()
                    .filter(question -> question.category().equals(category))
                    .map(QuestionReport::score)
                    .toList();
            if (!inCategory.isEmpty()) {
                byCategory.put(category, metrics(inCategory));
            }
        }
        return new Summary(
                metrics(scored.stream().map(QuestionReport::score).toList()),
                byCategory,
                questions.size() - scored.size(),
                (int) questions.stream()
                        .filter(question -> !question.complete())
                        .count(),
                latency(questions.stream()
                        .mapToLong(QuestionReport::latencyMillis)
                        .sorted()
                        .toArray()));
    }

    /** The metrics of {@code scores}. */
    public static Metrics metrics(List<Score> scores) {
        int total = scores.size();
        double mrr = total == 0
                ? 0
                : scores.stream().mapToDouble(Score::reciprocalRank).sum() / total;
        return new Metrics(
                total,
                new Rate(count(scores, score -> score.hitAt(5)), total),
                new Rate(count(scores, score -> score.hitAt(10)), total),
                new Rate(count(scores, score -> score.allAt(10)), total),
                mrr,
                new Rate(count(scores, Score::inEvidence), total));
    }

    private static int count(List<Score> scores, java.util.function.Predicate<Score> test) {
        return (int) scores.stream().filter(test).count();
    }

    /** Nearest-rank percentiles of sorted values; all 0 without values. */
    static Latency latency(long[] sortedMillis) {
        if (sortedMillis.length == 0) {
            return new Latency(0, 0, 0);
        }
        return new Latency(
                percentile(sortedMillis, 50), percentile(sortedMillis, 95), sortedMillis[sortedMillis.length - 1]);
    }

    private static long percentile(long[] sorted, int percent) {
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }
}
