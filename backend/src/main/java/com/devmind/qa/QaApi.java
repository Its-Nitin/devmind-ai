package com.devmind.qa;

import java.time.Duration;

/**
 * Q&amp;A without the conversation, for the evaluation runner (M4 step 8): the same retrieval, gate, prompt, model call
 * and citation validation as the chat endpoint, but nothing is stored and a model failure is reported instead of
 * thrown.
 */
public interface QaApi {

    /**
     * Answers {@code question} at {@code commitSha} and reports every step. Doesn't check access: the caller has
     * already authorized the project with {@code ProjectAccessPolicy} (SEC-1) and passes the internal ID it got back.
     *
     * @param projectInternalId internal project ID, as returned by {@code ProjectAccessPolicy.requireOwner}
     * @param commitSha a full commit SHA, or an unambiguous prefix of at least 7 characters
     * @throws com.devmind.shared.NotFoundException ({@code revision-not-found}) if the project has no such revision
     * @throws com.devmind.shared.ConflictException if the revision isn't READY, is ambiguous, or is outdated
     * @throws com.devmind.ai.EmbeddingUnavailableException if the embedding model can't tell which model it serves
     */
    QaTrace trace(long projectInternalId, String commitSha, String question);

    /** Returns the configured answer settings, {@code devmind.qa.*}, for reports to record; never null. */
    Settings settings();

    /**
     * What decides an answer besides the retrieval config.
     *
     * @param prompt the answer template's ID, e.g. {@code qa-answer}
     * @param promptVersion its version
     * @param maxOutputTokens the answer's output budget, before the chat config's cap
     * @param timeout the per-attempt limit, before the chat config's cap
     * @param minVectorSimilarity the abstention gate's vector threshold (AI-9)
     * @param minLexicalScore the abstention gate's lexical threshold (AI-9)
     */
    record Settings(
            String prompt,
            int promptVersion,
            int maxOutputTokens,
            double temperature,
            Duration timeout,
            double minVectorSimilarity,
            double minLexicalScore) {}
}
