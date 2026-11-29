package com.devmind.retrieval.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * A question prepared for the retrievers, scoped to one revision (DB-7).
 *
 * @param revisionId internal revision ID
 * @param embeddingModelId the model whose vectors the revision's chunks have
 * @param question the question as asked; the vector retriever embeds it
 * @param lexicalText the question plus its split identifiers, for {@code websearch_to_tsquery}
 * @param orTerms the distinct lowercase words of {@code lexicalText}, for the OR fallback
 * @param identifierTokens identifier-like tokens of the question
 * @param symbolTerms names the symbol retriever looks up
 */
public record RetrievalQuery(
        long revisionId,
        long embeddingModelId,
        String question,
        String lexicalText,
        List<String> orTerms,
        List<String> identifierTokens,
        List<String> symbolTerms) {

    /** @throws NullPointerException if any reference component is null */
    public RetrievalQuery {
        Objects.requireNonNull(question, "question");
        Objects.requireNonNull(lexicalText, "lexicalText");
        orTerms = List.copyOf(orTerms);
        identifierTokens = List.copyOf(identifierTokens);
        symbolTerms = List.copyOf(symbolTerms);
    }

    /** Leaves out the question: it may quote source code (OBS-3). */
    @Override
    public String toString() {
        return "RetrievalQuery[revision=" + revisionId + ", model=" + embeddingModelId + ", identifiers="
                + identifierTokens.size() + "]";
    }
}
