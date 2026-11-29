package com.devmind.retrieval.internal.application;

import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.persistence.RetrievalQueries;
import com.devmind.retrieval.internal.persistence.RetrievalQueries.ScoredChunk;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Full-text search over the chunks' identifier-split {@code search_tsv} (ADR-0007, architecture §7.2). First every word
 * must match ({@code websearch_to_tsquery}); a long question rarely has all its words in one chunk, so if that finds
 * fewer than {@code orFallbackBelow} chunks, any word may match instead.
 */
@Component
class LexicalRetriever implements Retriever {

    private final RetrievalQueries queries;
    private final ReadTransactions transactions;

    LexicalRetriever(RetrievalQueries queries, ReadTransactions transactions) {
        this.queries = queries;
        this.transactions = transactions;
    }

    @Override
    public RetrieverName name() {
        return RetrieverName.LEXICAL;
    }

    @Override
    public RetrieverHits retrieve(RetrievalQuery query, RetrievalConfig config) {
        int limit = config.topNPerRetriever();
        int normalization = config.lexical().rankNormalization();
        return transactions.read(() -> {
            queries.useStatementTimeout(config.retrieverTimeout());
            List<ScoredChunk> hits = queries.lexicalAll(query.revisionId(), query.lexicalText(), normalization, limit);
            if (config.lexical().orFallback()
                    && hits.size() < config.lexical().orFallbackBelow()
                    && !query.orTerms().isEmpty()) {
                return new RetrieverHits(
                        Retriever.ranked(queries.lexicalAny(query.revisionId(), query.orTerms(), normalization, limit)),
                        LexicalMode.OR);
            }
            return new RetrieverHits(Retriever.ranked(hits), LexicalMode.AND);
        });
    }
}
