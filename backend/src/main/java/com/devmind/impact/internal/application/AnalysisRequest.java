package com.devmind.impact.internal.application;

import java.util.Map;
import java.util.Optional;

/**
 * An ANALYSIS job's payload: the two commits, as full SHAs. The job resolves them again when it runs, so a revision
 * deleted or outdated since submit fails the job with that reason.
 */
record AnalysisRequest(String baseSha, String headSha) {

    private static final String BASE_SHA = "baseSha";
    private static final String HEAD_SHA = "headSha";

    Map<String, Object> toPayload() {
        return Map.of(BASE_SHA, baseSha, HEAD_SHA, headSha);
    }

    /** Reads a payload written by {@link #toPayload()}; empty if it's malformed. */
    static Optional<AnalysisRequest> fromPayload(Map<String, Object> payload) {
        if (payload.get(BASE_SHA) instanceof String base && payload.get(HEAD_SHA) instanceof String head) {
            return Optional.of(new AnalysisRequest(base, head));
        }
        return Optional.empty();
    }
}
