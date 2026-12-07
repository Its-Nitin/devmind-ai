package com.devmind.qa.internal.web;

import com.devmind.identity.CurrentUser;
import com.devmind.project.ProjectId;
import com.devmind.qa.internal.application.ConversationService;
import com.devmind.qa.internal.application.QaService;
import com.devmind.qa.internal.web.ChatResponses.ChatResponse;
import com.devmind.qa.internal.web.ChatResponses.ConversationResponse;
import com.devmind.qa.internal.web.ChatResponses.MessageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Grounded Q&amp;A about one indexed revision, and the stored conversations (M4 step 6; ARCH-9: validate, call one
 * service method, map). The chat call is synchronous: a local model may take minutes, bounded by the configured model
 * timeout (ERR-6). Rate limits come in M6 (SEC-8).
 */
@RestController
@Tag(name = "Chat")
class ChatController {

    /** A full commit SHA, or a prefix of at least 7 characters. */
    private static final String SHA = "^[0-9a-f]{7,40}$";

    private static final int MAX_PAGE_SIZE = 100;

    private final QaService qa;
    private final ConversationService conversations;
    private final CurrentUser currentUser;

    ChatController(QaService qa, ConversationService conversations, CurrentUser currentUser) {
        this.qa = qa;
        this.conversations = conversations;
        this.currentUser = currentUser;
    }

    /**
     * @param question the question about the code
     * @param revision the commit to answer at: a full SHA, or a unique prefix of at least 7 characters
     * @param conversationId the conversation to add to; a new one is started when omitted
     */
    record ChatRequest(
            @NotBlank @Size(max = 2000) String question,
            @NotNull @Pattern(regexp = SHA) String revision,
            @Schema(nullable = true) @Nullable UUID conversationId) {}

    @PostMapping("/api/projects/{projectId}/chat")
    @Operation(
            summary = "Ask a question about a revision",
            description = "Retrieves evidence from one indexed revision and, if any is relevant, asks the chat model. "
                    + "Every citation is an evidence ID the server issued and resolved to lines of that revision. "
                    + "Abstaining and falling back to evidence are answers (mode), not errors. The question and the "
                    + "answer are stored in the conversation.")
    @ApiResponse(
            responseCode = "404",
            description = "No such project, conversation (code: conversation-not-found) or revision "
                    + "(code: revision-not-found)")
    @ApiResponse(
            responseCode = "409",
            description = "The revision isn't READY (code: revision-not-ready), the prefix matches several commits "
                    + "(code: revision-ambiguous), or it was indexed with another embedding model "
                    + "(code: revision-outdated)")
    @ApiResponse(
            responseCode = "503",
            description = "The chat model timed out or failed (code: model-unavailable; the problem also has "
                    + "revision and evidence, the evidence found), or the embedding model can't be reached "
                    + "(code: embedding-unavailable, embedding-model-not-found). Nothing is stored.")
    ChatResponse chat(@PathVariable UUID projectId, @Valid @RequestBody ChatRequest request) {
        return ChatResponse.of(qa.ask(
                currentUser.id(),
                new ProjectId(projectId),
                request.question(),
                request.revision(),
                request.conversationId()));
    }

    /** Pages are zero-based; newest first. */
    @GetMapping("/api/projects/{projectId}/conversations")
    @Operation(summary = "List your conversations about a project")
    PagedModel<ConversationResponse> listConversations(
            @PathVariable UUID projectId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return new PagedModel<>(conversations
                .list(currentUser.id(), new ProjectId(projectId), PageRequest.of(page, size))
                .map(ConversationResponse::of));
    }

    /** Pages are zero-based; oldest first, a question before its answer. */
    @GetMapping("/api/conversations/{conversationId}/messages")
    @Operation(summary = "List the messages of one of your conversations")
    PagedModel<MessageResponse> listMessages(
            @PathVariable UUID conversationId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return new PagedModel<>(conversations
                .messages(currentUser.id(), conversationId, PageRequest.of(page, size))
                .map(MessageResponse::of));
    }
}
