package com.devmind.retrieval;

import java.util.List;
import java.util.Objects;

/**
 * The evidence for a question in one revision.
 *
 * @param commitSha the full SHA of the revision searched (API-7)
 * @param evidence the packed evidence, best first, within the config's {@code finalK} and token budget
 * @param candidates the whole fused ranking the evidence was packed from, best first
 * @param diagnostics what each retriever did
 */
public record RetrievalResult(
        String commitSha, List<Evidence> evidence, List<FusedCandidate> candidates, RetrievalDiagnostics diagnostics) {

    /** @throws NullPointerException if any component is null */
    public RetrievalResult {
        Objects.requireNonNull(commitSha, "commitSha");
        Objects.requireNonNull(diagnostics, "diagnostics");
        evidence = List.copyOf(evidence);
        candidates = List.copyOf(candidates);
    }
}
