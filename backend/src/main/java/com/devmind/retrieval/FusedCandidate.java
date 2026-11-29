package com.devmind.retrieval;

import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One chunk of the fused ranking, before packing: what the evaluation scores Recall@k and MRR on, and what failure
 * analysis reads to tell a recall miss from a ranking miss.
 *
 * @param chunkId internal chunk ID, never sent to clients (API-5)
 * @param path repository-relative path in the revision
 * @param symbol the chunk's symbol key; null for text windows
 * @param startLine first line, 1-based
 * @param endLine last line, inclusive
 * @param fusedScore its RRF score
 * @param ranks the 1-based rank each retriever that returned it gave it
 */
public record FusedCandidate(
        long chunkId,
        String path,
        @Nullable String symbol,
        int startLine,
        int endLine,
        double fusedScore,
        Map<RetrieverName, Integer> ranks) {

    /** @throws NullPointerException if {@code path} or {@code ranks} is null */
    public FusedCandidate {
        Objects.requireNonNull(path, "path");
        ranks = Evidence.copy(ranks);
    }
}
