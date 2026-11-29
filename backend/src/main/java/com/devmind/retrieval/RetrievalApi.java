package com.devmind.retrieval;

/** Hybrid retrieval over one indexed revision (ADR-0007), for Q&A (M4) and the evaluation runner. */
public interface RetrievalApi {

    /**
     * Finds and packs the evidence for {@code question} in the revision of {@code commitSha}. Doesn't check access:
     * the caller has already authorized the project with {@code ProjectAccessPolicy} (SEC-1) and passes the internal
     * ID it got back. A retriever that fails or times out is reported in the diagnostics instead of failing the call.
     *
     * @param projectInternalId internal project ID, as returned by {@code ProjectAccessPolicy.requireOwner}
     * @param commitSha a full commit SHA, or an unambiguous prefix of at least 7 characters
     * @param question the question, as asked
     * @param config the parameters; {@link #defaultConfig()} unless an experiment changes them
     * @return the evidence, never null; empty if nothing matched
     * @throws com.devmind.shared.NotFoundException ({@code revision-not-found}) if the project has no such revision
     * @throws com.devmind.shared.ConflictException if the revision is ambiguous, not READY, or indexed under another
     *     embedding model (see {@code IndexingApi.readyRevision})
     * @throws com.devmind.ai.EmbeddingUnavailableException if the model server can't tell which model it serves
     */
    RetrievalResult retrieve(long projectInternalId, String commitSha, String question, RetrievalConfig config);

    /** Returns the configured parameters, {@code devmind.retrieval.*}; never null. */
    RetrievalConfig defaultConfig();
}
