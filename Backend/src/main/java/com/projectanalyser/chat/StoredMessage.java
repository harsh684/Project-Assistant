package com.projectanalyser.chat;

import com.projectanalyser.tools.ToolInvocation;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * One persisted turn.
 *
 * The trace and citations are stored on the message rather than in child tables
 * (see V4__chat.sql): they are written once, read whole, and never queried by
 * their contents, so two more tables and two more joins would buy nothing.
 */
public record StoredMessage(
        long id,
        long conversationId,
        String role,
        String content,
        List<ToolInvocation> toolTrace,
        List<Citation> citations,
        BigDecimal costUsd,
        OffsetDateTime createdAt
) {
    public boolean fromUser() {
        return "user".equals(role);
    }
}
