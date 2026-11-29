package com.devmind.retrieval.internal.application;

import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.persistence.RetrievalQueries.ScoredChunk;
import java.util.List;
import java.util.stream.IntStream;

/** One way of finding chunks for a question in one revision (ADR-0007). Implementations are thread-safe. */
interface Retriever {

    RetrieverName name();

    /**
     * Returns at most {@code config.topNPerRetriever()} chunks of the query's revision, best first, ranked 1..n.
     * Runs its own short read-only transaction, and calls no model inside it (SPRING-2).
     */
    RetrieverHits retrieve(RetrievalQuery query, RetrievalConfig config);

    /** Ranks 1..n in the order a query returned the chunks. */
    static List<RankedChunk> ranked(List<ScoredChunk> hits) {
        return IntStream.range(0, hits.size())
                .mapToObj(i -> new RankedChunk(
                        hits.get(i).chunkId(), i + 1, hits.get(i).score()))
                .toList();
    }
}
