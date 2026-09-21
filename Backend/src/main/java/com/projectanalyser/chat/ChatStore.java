package com.projectanalyser.chat;

import com.projectanalyser.tools.ToolInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Conversation and message persistence.
 *
 * The trace and citation columns are JSONB, written through Jackson here rather
 * than mapped by Hibernate. That keeps one shape of truth: the records in this
 * package are what the API returns and what the database stores, with no entity
 * in between whose fields could drift from either.
 */
@Repository
public class ChatStore {

    private static final Logger log = LoggerFactory.getLogger(ChatStore.class);

    private static final TypeReference<List<ToolInvocation>> TRACE_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Citation>> CITATIONS_TYPE = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public ChatStore(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /* -------------------------------------------------------- conversations */

    @Transactional
    public Conversation createConversation(long repositoryId, long userId, String title) {
        return jdbc.sql("""
                        INSERT INTO conversations (repository_id, user_id, title)
                        VALUES (:repoId, :userId, :title)
                        RETURNING id, repository_id, user_id, title, created_at, updated_at
                        """)
                .param("repoId", repositoryId)
                .param("userId", userId)
                .param("title", title)
                .query(ChatStore::mapConversation)
                .single();
    }

    /**
     * Ownership is part of the lookup rather than a check after it, so a
     * conversation belonging to someone else is indistinguishable from one that
     * does not exist. The API never reveals that another user's data is there.
     */
    @Transactional(readOnly = true)
    public Optional<Conversation> find(long conversationId, long userId) {
        return jdbc.sql("""
                        SELECT id, repository_id, user_id, title, created_at, updated_at
                          FROM conversations
                         WHERE id = :id AND user_id = :userId
                        """)
                .param("id", conversationId)
                .param("userId", userId)
                .query(ChatStore::mapConversation)
                .optional();
    }

    @Transactional(readOnly = true)
    public List<Conversation> listForRepository(long repositoryId, long userId) {
        return jdbc.sql("""
                        SELECT id, repository_id, user_id, title, created_at, updated_at
                          FROM conversations
                         WHERE repository_id = :repoId AND user_id = :userId
                         ORDER BY updated_at DESC
                         LIMIT 50
                        """)
                .param("repoId", repositoryId)
                .param("userId", userId)
                .query(ChatStore::mapConversation)
                .list();
    }

    @Transactional
    public void touch(long conversationId) {
        jdbc.sql("UPDATE conversations SET updated_at = now() WHERE id = :id")
                .param("id", conversationId)
                .update();
    }

    @Transactional
    public void delete(long conversationId, long userId) {
        jdbc.sql("DELETE FROM conversations WHERE id = :id AND user_id = :userId")
                .param("id", conversationId)
                .param("userId", userId)
                .update();
    }

    /* ------------------------------------------------------------- messages */

    @Transactional
    public StoredMessage append(long conversationId,
                                String role,
                                String content,
                                List<ToolInvocation> trace,
                                List<Citation> citations,
                                BigDecimal costUsd) {
        return jdbc.sql("""
                        INSERT INTO chat_messages
                            (conversation_id, role, content, tool_trace, citations, cost_usd)
                        VALUES (:conversationId, :role, :content,
                                CAST(:trace AS jsonb), CAST(:citations AS jsonb), :cost)
                        RETURNING id, conversation_id, role, content, tool_trace, citations,
                                  cost_usd, created_at
                        """)
                .param("conversationId", conversationId)
                .param("role", role)
                .param("content", content)
                .param("trace", writeJson(trace))
                .param("citations", writeJson(citations))
                .param("cost", costUsd)
                .query(this::mapMessage)
                .single();
    }

    @Transactional(readOnly = true)
    public List<StoredMessage> messages(long conversationId) {
        return jdbc.sql("""
                        SELECT id, conversation_id, role, content, tool_trace, citations,
                               cost_usd, created_at
                          FROM chat_messages
                         WHERE conversation_id = :conversationId
                         ORDER BY id
                        """)
                .param("conversationId", conversationId)
                .query(this::mapMessage)
                .list();
    }

    /** The last n messages, oldest first - what gets replayed into a follow-up. */
    @Transactional(readOnly = true)
    public List<StoredMessage> recentMessages(long conversationId, int limit) {
        List<StoredMessage> newestFirst = jdbc.sql("""
                        SELECT id, conversation_id, role, content, tool_trace, citations,
                               cost_usd, created_at
                          FROM chat_messages
                         WHERE conversation_id = :conversationId
                         ORDER BY id DESC
                         LIMIT :max
                        """)
                .param("conversationId", conversationId)
                .param("max", limit)
                .query(this::mapMessage)
                .list();
        return newestFirst.reversed();
    }

    /* -------------------------------------------------------------- mapping */

    private static Conversation mapConversation(ResultSet rs, int rowNum) throws SQLException {
        return new Conversation(
                rs.getLong("id"),
                rs.getLong("repository_id"),
                rs.getLong("user_id"),
                rs.getString("title"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private StoredMessage mapMessage(ResultSet rs, int rowNum) throws SQLException {
        return new StoredMessage(
                rs.getLong("id"),
                rs.getLong("conversation_id"),
                rs.getString("role"),
                rs.getString("content"),
                readJson(rs.getString("tool_trace"), TRACE_TYPE),
                readJson(rs.getString("citations"), CITATIONS_TYPE),
                rs.getBigDecimal("cost_usd"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private String writeJson(Object value) {
        return value == null || (value instanceof List<?> list && list.isEmpty())
                ? null
                : json.writeValueAsString(value);
    }

    /**
     * A message whose JSON will not parse still has its prose, which is the part
     * the user came for. Losing the trace is a degraded read; throwing here would
     * make the whole conversation unopenable.
     */
    private <T> List<T> readJson(String raw, TypeReference<List<T>> type) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, type);
        } catch (RuntimeException ex) {
            log.warn("Could not deserialise a stored message column; returning empty", ex);
            return List.of();
        }
    }
}
