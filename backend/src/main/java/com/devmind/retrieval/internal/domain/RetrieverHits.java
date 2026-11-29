package com.devmind.retrieval.internal.domain;

import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What one retriever returned.
 *
 * @param chunks best first, ranks 1..n
 * @param lexicalMode the full-text query form that produced them; null for the other retrievers
 */
public record RetrieverHits(
        List<RankedChunk> chunks, @Nullable LexicalMode lexicalMode) {

    public RetrieverHits {
        chunks = List.copyOf(chunks);
    }

    /** Hits of a retriever that has no mode to report. */
    public static RetrieverHits of(List<RankedChunk> chunks) {
        return new RetrieverHits(chunks, null);
    }
}
