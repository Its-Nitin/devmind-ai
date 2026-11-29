package com.devmind.retrieval;

/** The retrievers that hybrid retrieval fuses (ADR-0007). */
public enum RetrieverName {
    /** Full-text search over identifier-split chunk text, ranked by {@code ts_rank_cd}. */
    LEXICAL,
    /** Cosine nearest neighbours of the query embedding among the revision's chunk vectors. */
    VECTOR,
    /** Symbols named like the query's identifiers, exact matches before trigram-similar ones. */
    SYMBOL
}
