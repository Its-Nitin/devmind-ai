package com.devmind.retrieval.internal.domain;

/**
 * One chunk a retriever returned.
 *
 * @param chunkId internal chunk ID
 * @param rank 1-based position in the retriever's list
 * @param rawScore the retriever's own score: {@code ts_rank_cd}, cosine similarity, or the symbol match score; not
 *     comparable across retrievers, which is why fusion uses ranks (ADR-0007)
 */
public record RankedChunk(long chunkId, int rank, double rawScore) {

    /** @throws IllegalArgumentException if {@code rank} is below 1 */
    public RankedChunk {
        if (rank < 1) {
            throw new IllegalArgumentException("ranks are 1-based");
        }
    }
}
