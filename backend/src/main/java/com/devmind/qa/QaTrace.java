package com.devmind.qa;

import com.devmind.ai.StructuredResult;
import com.devmind.ai.Usage;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Every step of one answer, for the evaluation runner (M4 step 8): the gate's signals, the model's output before and
 * after citation validation, and the cost. The unvalidated output is what a UI without the validator would have shown
 * (Experiment C); it's never served to a client.
 *
 * @param revision the full commit SHA it was answered at
 * @param outcome what the chat endpoint would show; null when the model timed out or failed, where it returns a 503
 * @param evidence what the model was given (or would have been, when the gate abstained), in packed order
 * @param gate the abstention gate's decision (AI-9)
 * @param model the model call; null when the gate abstained and no model was called
 * @param droppedCitations evidence IDs the citation validator removed, each occurrence counted (AI-5)
 * @param retrievalMillis the whole retrieval
 * @param warnings user-facing notes, e.g. a retriever that failed, so the evidence may be incomplete
 */
public record QaTrace(
        String revision,
        @Nullable QaOutcome outcome,
        List<CitedEvidence> evidence,
        Gate gate,
        @Nullable ModelCall model,
        int droppedCitations,
        long retrievalMillis,
        List<String> warnings) {

    /** @throws NullPointerException if a non-null component is null */
    public QaTrace {
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(gate, "gate");
        evidence = List.copyOf(evidence);
        warnings = List.copyOf(warnings);
    }

    /**
     * The abstention gate's decision and the signals it read.
     *
     * @param clears whether the evidence was worth a model call
     * @param bestVectorSimilarity the best cosine similarity among the evidence; null if the vector retriever returned
     *     none of it
     * @param lexicalTopScore the lexical retriever's rank-1 {@code ts_rank_cd}; null if it found nothing or failed
     */
    public record Gate(
            boolean clears,
            int evidenceItems,
            boolean exactSymbolHit,
            @Nullable Double bestVectorSimilarity,
            @Nullable Double lexicalTopScore) {}

    /**
     * The model call.
     *
     * @param outcome how it ended, repair included
     * @param model the model that answered, or the configured one
     * @param usage tokens across the call and its repair
     * @param latencyMillis wall time across all attempts; the original call's when replayed from the cache
     * @param cached whether it was replayed from the evaluation response cache
     * @param validationErrors why the output was invalid, without its content
     * @param output the schema-valid output before citation validation; null unless the outcome is OK or REPAIRED
     */
    public record ModelCall(
            StructuredResult.Outcome outcome,
            String model,
            Usage usage,
            long latencyMillis,
            boolean cached,
            List<String> validationErrors,
            @Nullable RawAnswer output) {

        public ModelCall {
            Objects.requireNonNull(outcome, "outcome");
            validationErrors = List.copyOf(validationErrors);
        }
    }

    /**
     * The model's answer as it came back: valid against the schema, citations not yet checked.
     *
     * @param answerMarkers the IDs of the answer text's inline markers, in order, repeats included
     * @param claims each claim with every ID it cited
     */
    public record RawAnswer(
            String answer,
            List<String> answerMarkers,
            List<RawClaim> claims,
            List<String> uncertainties,
            List<String> suggestedTests,
            boolean insufficientEvidence) {

        public RawAnswer {
            Objects.requireNonNull(answer, "answer");
            answerMarkers = List.copyOf(answerMarkers);
            claims = List.copyOf(claims);
            uncertainties = List.copyOf(uncertainties);
            suggestedTests = List.copyOf(suggestedTests);
        }
    }

    /** One claim as the model wrote it. */
    public record RawClaim(String text, List<String> evidenceIds) {

        public RawClaim {
            Objects.requireNonNull(text, "text");
            evidenceIds = List.copyOf(evidenceIds);
        }
    }
}
