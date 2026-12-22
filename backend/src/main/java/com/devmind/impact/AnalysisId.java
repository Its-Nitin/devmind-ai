package com.devmind.impact;

import java.util.Objects;
import java.util.UUID;

/**
 * An analysis's public identifier: the {@code analysis_run.public_id} UUID used in URLs (JAVA-4, API-5).
 *
 * @param value the UUID, never null
 */
public record AnalysisId(UUID value) {

    /** @throws NullPointerException if {@code value} is null */
    public AnalysisId {
        Objects.requireNonNull(value, "value");
    }
}
