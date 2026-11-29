package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.FusedCandidate;
import com.devmind.retrieval.RetrieverName;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Scores one question's retrieval against its expected evidence (M3 step 5). Ranks are positions in the fused ranking
 * (before packing), so Recall@k measures the retrievers and fusion, not the token budget; whether the packed evidence
 * has an expected item is scored separately.
 */
public final class QuestionScorer {

    private QuestionScorer() {}

    /**
     * How one expected item was found.
     *
     * @param bestRank the 1-based fused rank of the best candidate matching it; null if no candidate does, meaning no
     *     retriever had it in its top N (a recall miss rather than a ranking one)
     * @param evidenceId the first packed evidence item matching it; null if packing left it out
     * @param retrieverRanks each retriever's rank for that best candidate; empty if none matched
     */
    public record ExpectedResult(
            Expected item,
            @Nullable Integer bestRank,
            @Nullable String evidenceId,
            Map<RetrieverName, Integer> retrieverRanks) {

        public ExpectedResult {
            Objects.requireNonNull(item, "item");
            retrieverRanks = RetrievalReport.inRetrieverOrder(retrieverRanks);
        }
    }

    /**
     * One question's score.
     *
     * @param firstHitRank the fused rank of the first candidate that matches any expected item; null if none does
     * @param expected per expected item, in dataset order
     */
    public record Score(@Nullable Integer firstHitRank, List<ExpectedResult> expected) {

        public Score {
            expected = List.copyOf(expected);
        }

        /** Whether an expected item is in the top {@code k}. */
        public boolean hitAt(int k) {
            return firstHitRank != null && firstHitRank <= k;
        }

        /** Whether every expected item is in the top {@code k}; false without expected items. */
        public boolean allAt(int k) {
            return !expected.isEmpty()
                    && expected.stream().allMatch(result -> result.bestRank() != null && result.bestRank() <= k);
        }

        /** {@code 1 / firstHitRank}, or 0 without a hit. */
        public double reciprocalRank() {
            return firstHitRank == null ? 0 : 1.0 / firstHitRank;
        }

        /** Whether the packed evidence has any expected item. */
        public boolean inEvidence() {
            return expected.stream().anyMatch(result -> result.evidenceId() != null);
        }
    }

    /** Scores {@code question} against the fused {@code candidates} and the packed {@code evidence}. */
    public static Score score(Question question, List<FusedCandidate> candidates, List<Evidence> evidence) {
        Integer firstHit = null;
        for (int i = 0; i < candidates.size() && firstHit == null; i++) {
            FusedCandidate candidate = candidates.get(i);
            if (question.expected().stream().anyMatch(expected -> matches(expected, candidate))) {
                firstHit = i + 1;
            }
        }
        List<ExpectedResult> results = new ArrayList<>();
        for (Expected expected : question.expected()) {
            results.add(result(expected, candidates, evidence));
        }
        return new Score(firstHit, results);
    }

    /** Whether {@code candidate} is {@code expected}. */
    public static boolean matches(Expected expected, FusedCandidate candidate) {
        return EvidenceMatcher.matches(
                expected, candidate.path(), candidate.symbol(), candidate.startLine(), candidate.endLine());
    }

    private static ExpectedResult result(Expected expected, List<FusedCandidate> candidates, List<Evidence> evidence) {
        Integer bestRank = null;
        Map<RetrieverName, Integer> ranks = Map.of();
        for (int i = 0; i < candidates.size(); i++) {
            if (matches(expected, candidates.get(i))) {
                bestRank = i + 1;
                ranks = candidates.get(i).ranks();
                break;
            }
        }
        String evidenceId = evidence.stream()
                .filter(item ->
                        EvidenceMatcher.matches(expected, item.path(), item.symbol(), item.startLine(), item.endLine()))
                .map(Evidence::evidenceId)
                .findFirst()
                .orElse(null);
        return new ExpectedResult(expected, bestRank, evidenceId, ranks);
    }
}
