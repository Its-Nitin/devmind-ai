package com.devmind.qa.internal.web;

import com.devmind.qa.CitedEvidence;
import com.devmind.qa.ValidatedClaim;
import com.devmind.qa.internal.application.ConversationService.ConversationSummary;
import com.devmind.qa.internal.application.ConversationService.MessageView;
import com.devmind.qa.internal.application.QaAnswer;
import com.devmind.qa.internal.application.QaAnswer.Mode;
import com.devmind.qa.internal.application.QaService.ChatResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Response bodies of the chat endpoints (API-1). Internal IDs never appear (API-5). */
final class ChatResponses {

    private ChatResponses() {}

    /**
     * The answer to one question.
     *
     * @param conversationId the conversation the question and answer were stored in
     * @param revision the full commit SHA the answer is about (API-7)
     * @param mode {@code ANSWERED}: an answer with validated citations. {@code EVIDENCE_ONLY}: no answer can be shown,
     *     only the evidence. {@code INSUFFICIENT_EVIDENCE}: the revision doesn't answer the question, as far as
     *     retrieval or the model can tell
     * @param reason why there's no answer: {@code NO_RELEVANT_EVIDENCE}, {@code MODEL_ABSTAINED}, {@code
     *     NO_VALID_CITATIONS} or {@code MODEL_OUTPUT_INVALID}; null when answered
     * @param answer the answer as plain text with inline {@code [E2]} markers, each naming an entry of {@code citations};
     *     null unless answered
     * @param claims the answer's statements and the evidence each cites
     * @param citations the evidence the answer cites, in order of first use
     * @param evidence the evidence shown instead of an answer (what the model saw, or the nearest found); empty when
     *     answered
     * @param uncertainties what the model was unsure about; claims that lost their citations start with
     *     {@code Unverified: }
     * @param suggestedTests tests the model suggests running
     * @param warnings notes for the user, e.g. a search that failed
     */
    record ChatResponse(
            UUID conversationId,
            String revision,
            Mode mode,
            @Schema(nullable = true) @Nullable String reason,
            @Schema(nullable = true) @Nullable String answer,
            List<ClaimResponse> claims,
            List<CitationResponse> citations,
            List<CitationResponse> evidence,
            List<String> uncertainties,
            List<String> suggestedTests,
            List<String> warnings,
            AnswerDiagnosticsResponse diagnostics) {

        static ChatResponse of(ChatResult result) {
            AnswerResponse body = AnswerResponse.of(result.answer());
            return new ChatResponse(
                    result.conversationId(),
                    result.revision(),
                    body.mode(),
                    body.reason(),
                    body.answer(),
                    body.claims(),
                    body.citations(),
                    body.evidence(),
                    body.uncertainties(),
                    body.suggestedTests(),
                    body.warnings(),
                    body.diagnostics());
        }
    }

    /** A stored answer; the fields mean what they mean in {@link ChatResponse}. */
    record AnswerResponse(
            Mode mode,
            @Schema(nullable = true) @Nullable String reason,
            @Schema(nullable = true) @Nullable String answer,
            List<ClaimResponse> claims,
            List<CitationResponse> citations,
            List<CitationResponse> evidence,
            List<String> uncertainties,
            List<String> suggestedTests,
            List<String> warnings,
            AnswerDiagnosticsResponse diagnostics) {

        static AnswerResponse of(QaAnswer answer) {
            QaAnswer.Diagnostics diagnostics = answer.diagnostics();
            return new AnswerResponse(
                    answer.mode(),
                    answer.reason(),
                    answer.answer(),
                    answer.claims().stream().map(ClaimResponse::of).toList(),
                    answer.citations().stream().map(CitationResponse::of).toList(),
                    answer.evidence().stream().map(CitationResponse::of).toList(),
                    answer.uncertainties(),
                    answer.suggestedTests(),
                    answer.warnings(),
                    new AnswerDiagnosticsResponse(
                            diagnostics.retrievalMs(),
                            diagnostics.modelMs(),
                            diagnostics.droppedCitations(),
                            diagnostics.model()));
        }
    }

    /**
     * A statement of the answer.
     *
     * @param evidenceIds the evidence it cites, each an entry of {@code citations}
     */
    record ClaimResponse(String text, List<String> evidenceIds) {

        static ClaimResponse of(ValidatedClaim claim) {
            return new ClaimResponse(claim.text(), claim.evidenceIds());
        }
    }

    /**
     * Evidence, resolved by the server from the ID the model saw (ADR-0008).
     *
     * @param evidenceId e.g. {@code E2}
     * @param path repository-relative path in the revision
     * @param symbol the symbol key; null for text
     * @param startLine first line, 1-based
     * @param endLine last line, inclusive
     */
    record CitationResponse(
            String evidenceId,
            String path,
            @Schema(nullable = true) @Nullable String symbol,
            int startLine,
            int endLine) {

        static CitationResponse of(CitedEvidence evidence) {
            return new CitationResponse(
                    evidence.evidenceId(),
                    evidence.path(),
                    evidence.symbol(),
                    evidence.startLine(),
                    evidence.endLine());
        }
    }

    /**
     * How the answer was produced.
     *
     * @param retrievalMs the whole retrieval
     * @param modelMs the model call, repair included; null if no model was called
     * @param droppedCitations evidence IDs removed because the model wasn't given them
     * @param model the model that answered; null if none was called
     */
    record AnswerDiagnosticsResponse(
            long retrievalMs,
            @Schema(nullable = true) @Nullable Long modelMs,
            int droppedCitations,
            @Schema(nullable = true) @Nullable String model) {}

    /**
     * A conversation in a list.
     *
     * @param title its first question
     * @param messages questions and answers stored
     */
    record ConversationResponse(
            UUID conversationId,
            @Schema(nullable = true) @Nullable String title,
            int messages,
            Instant createdAt,
            @Schema(nullable = true) @Nullable Instant lastMessageAt) {

        static ConversationResponse of(ConversationSummary summary) {
            return new ConversationResponse(
                    summary.conversationId(),
                    summary.title(),
                    summary.messages(),
                    summary.createdAt(),
                    summary.lastMessageAt());
        }
    }

    /**
     * A stored message.
     *
     * @param role {@code USER} (a question) or {@code ASSISTANT} (an answer)
     * @param content the question, or the answer text
     * @param revision the full commit SHA it was asked at
     * @param answer the full answer; null on questions
     */
    record MessageResponse(
            Role role,
            String content,
            String revision,
            Instant createdAt,
            @Schema(nullable = true) @Nullable AnswerResponse answer) {

        static MessageResponse of(MessageView message) {
            QaAnswer answer = message.answer();
            return new MessageResponse(
                    Role.valueOf(message.role()),
                    message.content(),
                    message.revision(),
                    message.createdAt(),
                    answer == null ? null : AnswerResponse.of(answer));
        }
    }

    /** Who wrote a message. */
    enum Role {
        USER,
        ASSISTANT
    }
}
