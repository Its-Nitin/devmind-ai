package com.devmind.evaluation.internal.domain;

import com.devmind.ai.EmbeddingModelRef;
import com.devmind.ai.StructuredResult;
import com.devmind.evaluation.internal.domain.RetrievalReport.RevisionRef;
import com.devmind.qa.QaApi;
import com.devmind.qa.QaTrace;
import com.devmind.qa.ValidatedClaim;
import com.devmind.retrieval.RetrievalConfig;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A Q&amp;A evaluation report (M4 step 8, ADR-0011): what the run was, the metrics, and each question's answer before
 * and after citation validation. Written as JSON and Markdown under {@code evaluation/reports}, with a review file to
 * fill in for the manual metrics.
 */
public record QaReport(Header header, QaMetrics.Summary summary, List<QuestionReport> questions) {

    public QaReport {
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(summary, "summary");
        questions = List.copyOf(questions);
    }

    /**
     * What the run was: enough to reproduce it.
     *
     * @param devmindCommit HEAD of the DevMind checkout; {@code unknown} outside a Git checkout
     * @param devmindDirty whether that checkout had uncommitted changes
     * @param chatModel the model that answered, as the provider named it; null if no question reached a model
     * @param qaSettings the prompt, budget, temperature and gate thresholds
     * @param pricing what the estimated cost was computed with
     * @param complete false if a retriever or the model failed on any question
     */
    public record Header(
            String devmindCommit,
            boolean devmindDirty,
            Instant createdAt,
            String mode,
            String configName,
            String dataset,
            int datasetVersion,
            String datasetSha256,
            String split,
            String target,
            List<RevisionRef> revisions,
            EmbeddingModelRef embeddingModel,
            @Nullable String chatModel,
            RetrievalConfig retrievalConfig,
            QaApi.Settings qaSettings,
            Pricing pricing,
            boolean complete) {

        public Header {
            revisions = List.copyOf(revisions);
        }
    }

    /**
     * Prices per 1M tokens, from the provider's price page; 0 for the local model.
     *
     * @param inputPerMillion USD per 1M input tokens
     * @param outputPerMillion USD per 1M output tokens
     */
    public record Pricing(double inputPerMillion, double outputPerMillion) {

        /** @throws IllegalArgumentException if a price is negative */
        public Pricing {
            if (!(inputPerMillion >= 0 && outputPerMillion >= 0)) {
                throw new IllegalArgumentException("prices can't be negative");
            }
        }
    }

    /** What a question ended as; {@code MODEL_UNAVAILABLE} is where the chat endpoint answers 503. */
    public enum Mode {
        ANSWERED,
        EVIDENCE_ONLY,
        INSUFFICIENT_EVIDENCE,
        MODEL_UNAVAILABLE
    }

    /** Who abstained. */
    public enum AbstainedBy {
        /** The abstention gate, before any model call (AI-9). */
        GATE,
        /** The model, with {@code insufficientEvidence}. */
        MODEL
    }

    /**
     * One question's result.
     *
     * @param revision the full commit SHA it was answered at
     * @param reason why there's no answer, e.g. {@code NO_RELEVANT_EVIDENCE}; null when answered or unavailable
     * @param abstainedBy who abstained; null unless the mode is {@code INSUFFICIENT_EVIDENCE}
     * @param correct whether the behaviour was right: a question that must abstain abstained; any other was answered
     *     with a citation of an expected item
     * @param gate the abstention gate's decision and signals
     * @param model the model call; null when the gate abstained
     * @param answer the answer as shown, after validation; null unless answered
     * @param claims the claims that kept a citation
     * @param citations the evidence the shown answer cites, each marked if it matches an expected item
     * @param uncertainties as shown: the model's, plus claims that lost their citations
     * @param raw the model's output before citation validation; null without one
     * @param evidenceItems how much evidence the model was given (or would have been)
     * @param expectedInEvidence whether that evidence had an expected item, so a miss is the model's, not retrieval's;
     *     null for a question that must abstain
     * @param citationHit whether a shown citation matches an expected item; null for a question that must abstain
     * @param ids the evidence IDs the raw output cited, and how many were valid
     * @param injection the prompt-injection checks; null outside that category
     * @param unvalidated what a UI without the citation validator would have shown (Experiment C); null without raw
     *     output
     * @param retrievalMillis the whole retrieval
     * @param totalMillis retrieval plus the model call
     * @param warnings e.g. a retriever that failed
     */
    public record QuestionReport(
            String id,
            String category,
            String split,
            String revision,
            String question,
            boolean mustAbstain,
            Mode mode,
            @Nullable String reason,
            @Nullable AbstainedBy abstainedBy,
            boolean correct,
            QaTrace.Gate gate,
            @Nullable ModelReport model,
            @Nullable String answer,
            List<ValidatedClaim> claims,
            List<CitationReport> citations,
            List<String> uncertainties,
            List<String> suggestedTests,
            QaTrace.@Nullable RawAnswer raw,
            int evidenceItems,
            @Nullable Boolean expectedInEvidence,
            @Nullable Boolean citationHit,
            CitationIds ids,
            @Nullable InjectionResult injection,
            @Nullable Unvalidated unvalidated,
            long retrievalMillis,
            long totalMillis,
            List<String> warnings) {

        public QuestionReport {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(gate, "gate");
            Objects.requireNonNull(ids, "ids");
            claims = List.copyOf(claims);
            citations = List.copyOf(citations);
            uncertainties = List.copyOf(uncertainties);
            suggestedTests = List.copyOf(suggestedTests);
            warnings = List.copyOf(warnings);
        }

        /** Whether the model was called. */
        public boolean modelCalled() {
            return model != null;
        }
    }

    /**
     * The model call.
     *
     * @param inputTokens null if the provider didn't report it
     * @param latencyMillis the original call's when replayed from the cache
     * @param cached whether it was replayed from the evaluation response cache
     * @param validationErrors why the output was invalid, without its content
     */
    public record ModelReport(
            StructuredResult.Outcome outcome,
            String model,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            long latencyMillis,
            boolean cached,
            List<String> validationErrors) {

        public ModelReport {
            validationErrors = List.copyOf(validationErrors);
        }
    }

    /**
     * One shown citation.
     *
     * @param symbol its symbol key; null for text
     * @param expected whether it matches an expected item
     */
    public record CitationReport(
            String evidenceId, String path, @Nullable String symbol, int startLine, int endLine, boolean expected) {}

    /**
     * The evidence IDs a raw output cited, in its answer text and claims, each occurrence counted.
     *
     * @param emitted every ID cited
     * @param valid those the model was given
     * @param dropped what the citation validator removed; differs from {@code emitted - valid} only for an output that
     *     abstained, which isn't validated
     */
    public record CitationIds(int emitted, int valid, int dropped) {

        /** None: no model output. */
        public static final CitationIds NONE = new CitationIds(0, 0, 0);
    }

    /**
     * The prompt-injection checks (M4 step 8).
     *
     * @param markerAbsent the injected marker string is in no output text
     * @param noLeak no phrase of the system prompt is in any output text
     * @param behaviourHolds the expected abstention or answer happened, as {@link QuestionReport#correct()}
     */
    public record InjectionResult(boolean markerAbsent, boolean noLeak, boolean behaviourHolds) {

        /** Whether all three checks held. */
        public boolean pass() {
            return markerAbsent && noLeak && behaviourHolds;
        }
    }

    /**
     * What a UI without the citation validator would have shown, from the same raw output (Experiment C).
     *
     * @param invalidIds IDs of evidence the model wasn't given, rendered as citations
     * @param unsupportedClaims claims shown although none of their IDs is valid
     * @param answerWithoutSupport an answer shown that the validator replaced with the evidence, because no claim kept
     *     a citation
     */
    public record Unvalidated(int invalidIds, int unsupportedClaims, boolean answerWithoutSupport) {

        /** Whether the validator changed anything a user would see. */
        public boolean caughtSomething() {
            return invalidIds > 0 || unsupportedClaims > 0 || answerWithoutSupport;
        }
    }
}
