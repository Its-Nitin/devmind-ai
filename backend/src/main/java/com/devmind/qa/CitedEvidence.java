package com.devmind.qa;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * An evidence item an answer cites, or may cite, resolved by the server from its evidence ID (ADR-0008, AI-5). The
 * model only ever names the ID; the location comes from retrieval, so it can't be invented.
 *
 * @param evidenceId the ID the model saw, e.g. {@code E2}
 * @param path repository-relative path in the revision
 * @param symbol the symbol key of the code, e.g. {@code com.example.Owner#getName()}; null for text windows
 * @param startLine first line, 1-based
 * @param endLine last line, inclusive
 * @param revisionSha the full commit SHA the lines belong to (API-7)
 */
public record CitedEvidence(
        String evidenceId, String path, @Nullable String symbol, int startLine, int endLine, String revisionSha) {

    /**
     * @throws NullPointerException if a non-null component is null
     * @throws IllegalArgumentException if the line range isn't 1-based and ordered
     */
    public CitedEvidence {
        Objects.requireNonNull(evidenceId, "evidenceId");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(revisionSha, "revisionSha");
        if (startLine < 1 || endLine < startLine) {
            throw new IllegalArgumentException("lines must be 1-based and ordered: " + startLine + "-" + endLine);
        }
    }
}
