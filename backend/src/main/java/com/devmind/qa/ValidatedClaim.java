package com.devmind.qa;

import java.util.List;
import java.util.Objects;

/**
 * A statement of an answer that kept at least one citation after validation (AI-5).
 *
 * @param text the statement, as the model wrote it
 * @param evidenceIds the evidence it cites, each one provided to the model, without duplicates, never empty
 */
public record ValidatedClaim(String text, List<String> evidenceIds) {

    /**
     * @throws NullPointerException if a component is null
     * @throws IllegalArgumentException if {@code evidenceIds} is empty
     */
    public ValidatedClaim {
        Objects.requireNonNull(text, "text");
        evidenceIds = List.copyOf(evidenceIds);
        if (evidenceIds.isEmpty()) {
            throw new IllegalArgumentException("a validated claim cites at least one evidence item");
        }
    }
}
