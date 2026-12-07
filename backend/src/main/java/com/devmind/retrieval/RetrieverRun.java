package com.devmind.retrieval;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * How one retriever did in one retrieval. A retriever that failed or timed out doesn't fail the retrieval: the
 * others' results are fused without it (ERR-6).
 *
 * @param retriever which one
 * @param status how it ended
 * @param hits chunks it returned
 * @param topScore the retriever's own score of its rank-1 chunk: {@code ts_rank_cd}, cosine similarity, or the
 *     symbol match score. Not comparable across retrievers, but an absolute signal within one, which RRF ranks
 *     discard; the Q&A abstention gate reads it (M4 step 5). Null when it returned nothing or didn't finish
 * @param millis how long it took, query embedding included; for a timeout, how long it was waited for
 * @param errorCode why it failed, e.g. {@code embedding-unavailable}; null unless {@link Status#FAILED}
 */
public record RetrieverRun(
        RetrieverName retriever,
        Status status,
        int hits,
        @Nullable Double topScore,
        long millis,
        @Nullable String errorCode) {

    /** @throws NullPointerException if {@code retriever} or {@code status} is null */
    public RetrieverRun {
        Objects.requireNonNull(retriever, "retriever");
        Objects.requireNonNull(status, "status");
    }

    /** How a retriever run ended. */
    public enum Status {
        OK,
        FAILED,
        TIMED_OUT
    }
}
