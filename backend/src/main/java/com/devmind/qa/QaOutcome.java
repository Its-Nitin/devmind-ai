package com.devmind.qa;

import java.util.List;
import java.util.Objects;

/**
 * How a question about one revision was answered (architecture §8.3, JAVA-7). Abstaining and falling back to evidence
 * are results, not exceptions (ERR-2).
 */
public sealed interface QaOutcome {

    /** Retrieval found nothing that clears the abstention gate, so no model was called (AI-9). */
    String NO_RELEVANT_EVIDENCE = "NO_RELEVANT_EVIDENCE";

    /** The model said the evidence doesn't answer the question. */
    String MODEL_ABSTAINED = "MODEL_ABSTAINED";

    /** No claim of the model's answer kept a citation of evidence it was given. */
    String NO_VALID_CITATIONS = "NO_VALID_CITATIONS";

    /** The model's output never parsed or validated, even after the repair call (AI-4). */
    String MODEL_OUTPUT_INVALID = "MODEL_OUTPUT_INVALID";

    /**
     * A grounded answer: every claim cites evidence the model was given.
     *
     * @param answer the answer text; its inline {@code [E3]} markers all name entries of {@code citations}
     * @param claims the statements that kept a citation
     * @param citations the distinct cited evidence, in order of first use (answer text first, then claims)
     * @param uncertainties what the model was unsure about, plus each claim that lost all its citations, prefixed
     *     {@code Unverified: }
     * @param suggestedTests tests the model suggests running
     * @param droppedCitations evidence IDs removed because the model wasn't given them, from claims and answer text
     */
    record Answered(
            String answer,
            List<ValidatedClaim> claims,
            List<CitedEvidence> citations,
            List<String> uncertainties,
            List<String> suggestedTests,
            int droppedCitations)
            implements QaOutcome {

        /**
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if there are no claims or citations, or the dropped count is negative
         */
        public Answered {
            Objects.requireNonNull(answer, "answer");
            claims = List.copyOf(claims);
            citations = List.copyOf(citations);
            uncertainties = List.copyOf(uncertainties);
            suggestedTests = List.copyOf(suggestedTests);
            if (claims.isEmpty() || citations.isEmpty()) {
                throw new IllegalArgumentException("an answer has at least one cited claim");
            }
            if (droppedCitations < 0) {
                throw new IllegalArgumentException("droppedCitations can't be negative");
            }
        }
    }

    /**
     * No answer can be shown, but the evidence can: the model's output was invalid, or it cited nothing it was given.
     *
     * @param reason {@link #NO_VALID_CITATIONS} or {@link #MODEL_OUTPUT_INVALID}
     * @param evidence everything the model was given, in packed order
     * @param warnings user-facing explanations of why there's no answer
     */
    record EvidenceOnly(String reason, List<CitedEvidence> evidence, List<String> warnings) implements QaOutcome {

        /** @throws NullPointerException if a component is null */
        public EvidenceOnly {
            Objects.requireNonNull(reason, "reason");
            evidence = List.copyOf(evidence);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * The revision doesn't answer the question, as far as retrieval or the model can tell.
     *
     * @param reason {@link #NO_RELEVANT_EVIDENCE} (before any model call) or {@link #MODEL_ABSTAINED}
     * @param nearestEvidence the closest evidence found, best first; possibly empty
     * @param uncertainties what the model said is missing; empty when no model was called
     */
    record InsufficientEvidence(String reason, List<CitedEvidence> nearestEvidence, List<String> uncertainties)
            implements QaOutcome {

        /** @throws NullPointerException if a component is null */
        public InsufficientEvidence {
            Objects.requireNonNull(reason, "reason");
            nearestEvidence = List.copyOf(nearestEvidence);
            uncertainties = List.copyOf(uncertainties);
        }
    }
}
