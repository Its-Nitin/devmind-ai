package com.devmind.qa.internal.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Conversations and their messages (V8). The caller owns the transaction. Every read is filtered by project and user:
 * no query here returns another user's conversation (SEC-1).
 */
@Repository
public class ConversationQueries {

    private static final String FIND = """
            SELECT id FROM conversation WHERE public_id = :publicId AND project_id = :projectId AND user_id = :userId""";

    private static final String FIND_OWNED = """
            SELECT id, project_id FROM conversation WHERE public_id = :publicId AND user_id = :userId""";

    private static final String INSERT_CONVERSATION = """
            INSERT INTO conversation (public_id, project_id, user_id, created_at)
            VALUES (:publicId, :projectId, :userId, :createdAt)
            RETURNING id""";

    private static final String INSERT_MESSAGE = """
            INSERT INTO chat_message (conversation_id, role, content, revision_id, answer, llm_call_id, created_at)
            VALUES (:conversationId, :role, :content, :revisionId, CAST(:answer AS jsonb), :llmCallId, :createdAt)""";

    private static final String COUNT_CONVERSATIONS = """
            SELECT count(*) FROM conversation WHERE project_id = :projectId AND user_id = :userId""";

    private static final String LIST_CONVERSATIONS = """
            SELECT c.public_id, c.created_at, first.content AS first_question, stats.messages, stats.last_at
              FROM conversation c
              JOIN LATERAL (SELECT count(*) AS messages, max(m.created_at) AS last_at
                              FROM chat_message m WHERE m.conversation_id = c.id) stats ON true
              LEFT JOIN LATERAL (SELECT m.content FROM chat_message m
                                  WHERE m.conversation_id = c.id AND m.role = 'USER'
                                  ORDER BY m.created_at, m.id LIMIT 1) first ON true
             WHERE c.project_id = :projectId AND c.user_id = :userId
             ORDER BY c.created_at DESC, c.id DESC
             LIMIT :limit OFFSET :offset""";

    private static final String COUNT_MESSAGES = "SELECT count(*) FROM chat_message WHERE conversation_id = :id";

    private static final String LIST_MESSAGES = """
            SELECT m.role, m.content, r.commit_sha, m.answer::text AS answer, m.created_at
              FROM chat_message m JOIN repository_revision r ON r.id = m.revision_id
             WHERE m.conversation_id = :id
             ORDER BY m.created_at, m.id
             LIMIT :limit OFFSET :offset""";

    private final JdbcClient jdbc;

    public ConversationQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A conversation, resolved to its internal IDs. */
    public record ConversationRef(long id, long projectId) {}

    /**
     * One message to store.
     *
     * @param role {@code USER} or {@code ASSISTANT}
     * @param answer the validated answer as JSON; set exactly on ASSISTANT messages
     * @param llmCallId the audit row of the model call behind an answer, if a model was called
     */
    public record NewMessage(
            String role,
            String content,
            long revisionId,
            @Nullable String answer,
            @Nullable Long llmCallId,
            Instant createdAt) {}

    /**
     * A row of the owner's conversation list.
     *
     * @param firstQuestion the first USER message; null if there is none
     */
    public record ConversationRow(
            UUID publicId,
            Instant createdAt,
            @Nullable String firstQuestion,
            int messages,
            @Nullable Instant lastAt) {}

    /**
     * A stored message.
     *
     * @param commitSha the full SHA of the revision it was asked at
     * @param answer the stored answer JSON; null on USER messages
     */
    public record MessageRow(
            String role,
            String content,
            String commitSha,
            @Nullable String answer,
            Instant createdAt) {}

    /** The internal ID of a conversation of this project and user. */
    public Optional<Long> find(UUID publicId, long projectId, UUID userId) {
        return jdbc.sql(FIND)
                .param("publicId", publicId)
                .param("projectId", projectId)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }

    /** A conversation of this user, in any project; the caller still checks the project (SEC-1). */
    public Optional<ConversationRef> findOwned(UUID publicId, UUID userId) {
        return jdbc.sql(FIND_OWNED)
                .param("publicId", publicId)
                .param("userId", userId)
                .query((rs, row) -> new ConversationRef(rs.getLong("id"), rs.getLong("project_id")))
                .optional();
    }

    /** Inserts a conversation and returns its internal ID. */
    public long insertConversation(UUID publicId, long projectId, UUID userId, Instant createdAt) {
        return jdbc.sql(INSERT_CONVERSATION)
                .param("publicId", publicId)
                .param("projectId", projectId)
                .param("userId", userId)
                .param("createdAt", utc(createdAt))
                .query(Long.class)
                .single();
    }

    /** Inserts one message of a conversation. */
    public void insertMessage(long conversationId, NewMessage message) {
        jdbc.sql(INSERT_MESSAGE)
                .param("conversationId", conversationId)
                .param("role", message.role())
                .param("content", message.content())
                .param("revisionId", message.revisionId())
                .param("answer", message.answer())
                .param("llmCallId", message.llmCallId())
                .param("createdAt", utc(message.createdAt()))
                .update();
    }

    /** How many conversations this user has in the project. */
    public long countConversations(long projectId, UUID userId) {
        return jdbc.sql(COUNT_CONVERSATIONS)
                .param("projectId", projectId)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    /** One page of this user's conversations in the project, newest first. */
    public List<ConversationRow> listConversations(long projectId, UUID userId, int limit, long offset) {
        return jdbc.sql(LIST_CONVERSATIONS)
                .param("projectId", projectId)
                .param("userId", userId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) -> new ConversationRow(
                        rs.getObject("public_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getString("first_question"),
                        rs.getInt("messages"),
                        instantOrNull(rs.getObject("last_at", OffsetDateTime.class))))
                .list();
    }

    /** How many messages a conversation has. */
    public long countMessages(long conversationId) {
        return jdbc.sql(COUNT_MESSAGES)
                .param("id", conversationId)
                .query(Long.class)
                .single();
    }

    /** One page of a conversation's messages, oldest first. */
    public List<MessageRow> listMessages(long conversationId, int limit, long offset) {
        return jdbc.sql(LIST_MESSAGES)
                .param("id", conversationId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) -> new MessageRow(
                        rs.getString("role"),
                        rs.getString("content"),
                        rs.getString("commit_sha"),
                        rs.getString("answer"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant instantOrNull(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }
}
