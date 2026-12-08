package com.devmind.qa.internal.application;

import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.ValidatedClaim;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A {@link QaOutcome} flattened for the API and for {@code chat_message.answer}, plus how it was produced. One shape
 * for every mode, so the stored answer and the live one read the same.
 *
 * @param mode which kind of outcome
 * @param reason why there's no answer, e.g. {@code NO_RELEVANT_EVIDENCE}; null when answered
 * @param answer the answer text with inline {@code [E3]} markers; null unless answered
 * @param claims the cited statements; empty unless answered
 * @param citations the evidence the answer cites, in order of first use; empty unless answered
 * @param evidence the evidence shown instead of an answer: everything the model saw, or the nearest evidence found;
 *     empty when answered
 * @param uncertainties what the model was unsure about, and claims that lost their citations
 * @param suggestedTests tests the model suggests running
 * @param warnings user-facing notes, e.g. a retriever that failed
 * @param diagnostics timings and validation counts
 */
public record QaAnswer(
        Mode mode,
        @Nullable String reason,
        @Nullable String answer,
        List<ValidatedClaim> claims,
        List<CitedEvidence> citations,
        List<CitedEvidence> evidence,
        List<String> uncertainties,
        List<String> suggestedTests,
        List<String> warnings,
        Diagnostics diagnostics) {

    /** @throws NullPointerException if a non-null component is null */
    public QaAnswer {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(diagnostics, "diagnostics");
        claims = List.copyOf(claims);
        citations = List.copyOf(citations);
        evidence = List.copyOf(evidence);
        uncertainties = List.copyOf(uncertainties);
        suggestedTests = List.copyOf(suggestedTests);
        warnings = List.copyOf(warnings);
    }

    /** The outcome kinds, as the API names them (API-9). */
    public enum Mode {
        ANSWERED,
        EVIDENCE_ONLY,
        INSUFFICIENT_EVIDENCE
    }

    /**
     * How an answer was produced.
     *
     * @param retrievalMs the whole retrieval
     * @param modelMs the model call, repair included; null if no model was called
     * @param droppedCitations evidence IDs the citation validator removed
     * @param model the model that answered; null if none was called
     */
    public record Diagnostics(
            long retrievalMs,
            @Nullable Long modelMs,
            int droppedCitations,
            @Nullable String model) {}

    /** Flattens {@code outcome}; {@code warnings} come before the outcome's own. */
    static QaAnswer of(QaOutcome outcome, List<String> warnings, Diagnostics diagnostics) {
        return switch (outcome) {
            case QaOutcome.Answered answered ->
                new QaAnswer(
                        Mode.ANSWERED,
                        null,
                        answered.answer(),
                        answered.claims(),
                        answered.citations(),
                        List.of(),
                        answered.uncertainties(),
                        answered.suggestedTests(),
                        warnings,
                        diagnostics);
            case QaOutcome.EvidenceOnly only -> {
                List<String> all = new ArrayList<>(warnings);
                all.addAll(only.warnings());
                yield new QaAnswer(
                        Mode.EVIDENCE_ONLY,
                        only.reason(),
                        null,
                        List.of(),
                        List.of(),
                        only.evidence(),
                        List.of(),
                        List.of(),
                        all,
                        diagnostics);
            }
            case QaOutcome.InsufficientEvidence insufficient ->
                new QaAnswer(
                        Mode.INSUFFICIENT_EVIDENCE,
                        insufficient.reason(),
                        null,
                        List.of(),
                        List.of(),
                        insufficient.nearestEvidence(),
                        insufficient.uncertainties(),
                        List.of(),
                        warnings,
                        diagnostics);
        };
    }
}
