package com.devmind.retrieval;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a retrieval did, for the debug endpoint and eval reports.
 *
 * @param identifierTokens identifier-like tokens found in the question, e.g. {@code findOwnerById}
 * @param lexicalMode which full-text query produced the lexical results; null if the lexical retriever didn't run or
 *     failed
 * @param runs one entry per enabled retriever, in {@link RetrieverName} order
 * @param packedTokens estimated tokens of the packed evidence
 * @param totalMillis the whole retrieval, revision lookup to packing
 */
public record RetrievalDiagnostics(
        List<String> identifierTokens,
        @Nullable LexicalMode lexicalMode,
        List<RetrieverRun> runs,
        int packedTokens,
        long totalMillis) {

    /** @throws NullPointerException if a list is null */
    public RetrievalDiagnostics {
        identifierTokens = List.copyOf(identifierTokens);
        runs = List.copyOf(runs);
    }

    /** The full-text query form that ran. */
    public enum LexicalMode {
        /** {@code websearch_to_tsquery}: every word must appear. */
        AND,
        /** The fallback: any word may appear, used when the AND query found too little. */
        OR
    }
}
