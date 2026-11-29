package com.devmind.indexing;

import com.devmind.ai.EmbeddingModelRef;
import java.util.Objects;

/**
 * A READY revision indexed under the current index config, so its chunks have vectors from the active embedding model.
 * For server-side use only: the IDs are internal (API-5).
 *
 * @param revisionId internal {@code repository_revision} ID, for revision-scoped reads (DB-7)
 * @param commitSha the full commit SHA, 40 lowercase hex characters
 * @param indexConfigHash the {@code index_config_hash} it was indexed under
 * @param embeddingModelId internal {@code embedding_model} ID of the model that embedded its chunks
 * @param embeddingModel that model: provider, name, dimensions and digest
 */
public record IndexedRevision(
        long revisionId,
        String commitSha,
        String indexConfigHash,
        long embeddingModelId,
        EmbeddingModelRef embeddingModel) {

    /** @throws NullPointerException if any reference component is null */
    public IndexedRevision {
        Objects.requireNonNull(commitSha, "commitSha");
        Objects.requireNonNull(indexConfigHash, "indexConfigHash");
        Objects.requireNonNull(embeddingModel, "embeddingModel");
    }
}
