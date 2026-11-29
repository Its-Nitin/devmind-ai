package com.devmind.retrieval.internal.application;

import com.devmind.ai.EmbeddingPort;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.persistence.RetrievalQueries;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Cosine nearest neighbours of the question's embedding among the revision's chunk vectors (ADR-0007). The question is
 * embedded with the model's query prefix before the transaction opens (SPRING-2); the HNSW scan iterates past chunks
 * of other revisions, so the revision filter can't starve it (pgvector's {@code hnsw.iterative_scan}).
 */
@Component
class VectorRetriever implements Retriever {

    private final EmbeddingPort embedding;
    private final RetrievalQueries queries;
    private final ReadTransactions transactions;

    VectorRetriever(EmbeddingPort embedding, RetrievalQueries queries, ReadTransactions transactions) {
        this.embedding = embedding;
        this.queries = queries;
        this.transactions = transactions;
    }

    @Override
    public RetrieverName name() {
        return RetrieverName.VECTOR;
    }

    @Override
    public RetrieverHits retrieve(RetrievalQuery query, RetrievalConfig config) {
        float[] vector = embedding.embedQuery(query.question());
        RetrievalConfig.Vector settings = config.vector();
        return transactions.read(() -> {
            queries.useStatementTimeout(config.retrieverTimeout());
            queries.useHnswSearch(
                    settings.efSearch(), settings.iterativeScan().name().toLowerCase(Locale.ROOT));
            return RetrieverHits.of(Retriever.ranked(
                    queries.nearest(query.revisionId(), query.embeddingModelId(), vector, config.topNPerRetriever())));
        });
    }
}
