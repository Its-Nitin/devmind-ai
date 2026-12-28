package com.devmind.impact.internal.domain;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * How the model's risk analysis went (M5 step 8); step 9 keeps it in {@code analysis_run.summary}.
 *
 * @param status whether INFERRED findings could be produced
 * @param evidenceItems blocks the model was given
 * @param diffLeftOut edits left out of the prompt: over the budget, or unquotable
 * @param impactedLeftOut impacted main-code symbols left out of the prompt
 * @param droppedFindings proposed findings dropped for citing nothing the model was given
 * @param droppedCitations evidence IDs dropped for not having been given
 * @param duplicatesOfVerified proposed findings dropped as repeats of a VERIFIED finding
 * @param mergedDuplicates proposed findings merged into another
 * @param llmCallId the {@code llm_call} audit row, when a call was made and audited; never sent to clients (API-5)
 * @param model the model that answered, or the configured one when none did; null when no call was made
 * @param inputTokens prompt tokens across the call and its repair; null when unknown or no call was made
 * @param outputTokens generated tokens, likewise
 * @param modelMillis wall time of the call and its repair; null when no call was made
 * @param cached whether the answer was replayed from the evaluation response cache (eval profile only)
 */
public record RiskAnalysis(
        Status status,
        int evidenceItems,
        int diffLeftOut,
        int impactedLeftOut,
        int droppedFindings,
        int droppedCitations,
        int duplicatesOfVerified,
        int mergedDuplicates,
        @Nullable Long llmCallId,
        @Nullable String model,
        @Nullable Integer inputTokens,
        @Nullable Integer outputTokens,
        @Nullable Long modelMillis,
        boolean cached) {

    /** The outcome of the analysis. */
    public enum Status {
        /** The model answered and its findings were validated; there may be none. */
        COMPLETED,
        /** Nothing to ask: no changed symbol, or no evidence fit the budget. No model call. */
        SKIPPED,
        /** The model timed out, failed, or gave output that never validated; only VERIFIED findings are listed. */
        UNAVAILABLE
    }

    public RiskAnalysis {
        Objects.requireNonNull(status, "status");
    }

    /** No model call, nothing dropped. */
    public static RiskAnalysis skipped(int diffLeftOut, int impactedLeftOut) {
        return new RiskAnalysis(
                Status.SKIPPED, 0, diffLeftOut, impactedLeftOut, 0, 0, 0, 0, null, null, null, null, null, false);
    }
}
