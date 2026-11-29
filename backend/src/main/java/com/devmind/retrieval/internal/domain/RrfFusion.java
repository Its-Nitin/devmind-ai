package com.devmind.retrieval.internal.domain;

import com.devmind.retrieval.RetrieverName;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal rank fusion (ADR-0007, architecture §7.3): {@code score(d) = Σ_r 1 / (k + rank_r(d))} over the
 * retrievers that returned {@code d}. Scale-free, so FTS, cosine and trigram scores never need to be compared.
 */
public final class RrfFusion {

    private static final Comparator<Fused> BEST_FIRST = Comparator.comparingDouble(Fused::score)
            .reversed()
            .thenComparingInt(Fused::bestRank)
            .thenComparingLong(Fused::chunkId);

    private RrfFusion() {}

    /**
     * A chunk of the fused ranking.
     *
     * @param ranks the rank each retriever that returned the chunk gave it
     */
    public record Fused(long chunkId, double score, Map<RetrieverName, Integer> ranks) {

        public Fused {
            ranks = Collections.unmodifiableMap(new EnumMap<>(ranks));
        }

        /** The best single rank any retriever gave it. */
        public int bestRank() {
            return Collections.min(ranks.values());
        }
    }

    /**
     * Fuses ranked lists into one, best first: by score, then by the best single rank, then by chunk ID, so equal
     * inputs give the same order whatever order the retrievers finished in. A chunk listed twice by one retriever
     * counts once, at its better rank.
     *
     * @param lists each retriever's chunks; a retriever with an empty list contributes nothing
     * @param k the RRF constant, positive
     */
    public static List<Fused> fuse(Map<RetrieverName, List<RankedChunk>> lists, int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("k must be positive");
        }
        if (lists.isEmpty()) {
            return List.of(); // EnumMap can't copy an empty plain map
        }
        Map<Long, EnumMap<RetrieverName, Integer>> ranks = new HashMap<>();
        // Retriever order, so the floating-point sums are added in the same order on every run.
        new EnumMap<>(lists).forEach((retriever, chunks) -> {
            for (RankedChunk chunk : chunks) {
                ranks.computeIfAbsent(chunk.chunkId(), id -> new EnumMap<>(RetrieverName.class))
                        .merge(retriever, chunk.rank(), Math::min);
            }
        });
        return ranks.entrySet().stream()
                .map(entry -> new Fused(entry.getKey(), score(entry.getValue(), k), entry.getValue()))
                .sorted(BEST_FIRST)
                .toList();
    }

    private static double score(Map<RetrieverName, Integer> ranks, int k) {
        double score = 0;
        for (int rank : ranks.values()) { // EnumMap: retriever order
            score += 1.0 / (k + rank);
        }
        return score;
    }
}
