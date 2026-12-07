package com.devmind.qa.internal.application;

import com.devmind.identity.UserId;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.qa.internal.domain.ConversationNotFoundException;
import com.devmind.qa.internal.persistence.ConversationQueries;
import com.devmind.qa.internal.persistence.ConversationQueries.ConversationRef;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Reads a user's stored conversations (M4 step 6). Every method checks ownership first (SEC-1). */
@Service
public class ConversationService {

    private final ProjectAccessPolicy accessPolicy;
    private final ConversationQueries conversations;
    private final JsonMapper json;

    ConversationService(ProjectAccessPolicy accessPolicy, ConversationQueries conversations, JsonMapper json) {
        this.accessPolicy = accessPolicy;
        this.conversations = conversations;
        this.json = json;
    }

    /**
     * A conversation in a list.
     *
     * @param title the first question; null if the conversation has none
     * @param messages how many messages it has, questions and answers
     * @param lastMessageAt when its newest message was stored; null if it has none
     */
    public record ConversationSummary(
            UUID conversationId,
            @Nullable String title,
            int messages,
            Instant createdAt,
            @Nullable Instant lastMessageAt) {}

    /**
     * A stored message.
     *
     * @param role {@code USER} or {@code ASSISTANT}
     * @param content the question, or the answer text (the mode name when there is no answer text)
     * @param revision the full commit SHA it was asked at (API-7)
     * @param answer the validated answer; null on questions
     */
    public record MessageView(
            String role,
            String content,
            String revision,
            Instant createdAt,
            @Nullable QaAnswer answer) {}

    /**
     * One page of {@code user}'s conversations in a project they own, newest first.
     *
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if {@code user} doesn't own the project
     */
    @Transactional(readOnly = true)
    public Page<ConversationSummary> list(UserId user, ProjectId project, Pageable page) {
        long projectId = accessPolicy.requireOwner(user, project);
        long total = conversations.countConversations(projectId, user.value());
        List<ConversationSummary> rows =
                conversations.listConversations(projectId, user.value(), page.getPageSize(), page.getOffset()).stream()
                        .map(row -> new ConversationSummary(
                                row.publicId(), row.firstQuestion(), row.messages(), row.createdAt(), row.lastAt()))
                        .toList();
        return new PageImpl<>(rows, page, total);
    }

    /**
     * One page of a conversation's messages, oldest first. The conversation resolves to its project, whose ownership is
     * checked as well as the conversation's (SEC-1).
     *
     * @throws com.devmind.shared.NotFoundException ({@code conversation-not-found}) if it isn't {@code user}'s, or
     *     ({@code project-not-found}) if they no longer own its project
     */
    @Transactional(readOnly = true)
    public Page<MessageView> messages(UserId user, UUID conversationId, Pageable page) {
        ConversationRef conversation =
                conversations.findOwned(conversationId, user.value()).orElseThrow(ConversationNotFoundException::new);
        accessPolicy.requireOwner(user, conversation.projectId());
        long total = conversations.countMessages(conversation.id());
        List<MessageView> rows =
                conversations.listMessages(conversation.id(), page.getPageSize(), page.getOffset()).stream()
                        .map(row -> {
                            String answer = row.answer();
                            return new MessageView(
                                    row.role(),
                                    row.content(),
                                    row.commitSha(),
                                    row.createdAt(),
                                    answer == null ? null : json.readValue(answer, QaAnswer.class));
                        })
                        .toList();
        return new PageImpl<>(rows, page, total);
    }
}
