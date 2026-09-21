package com.projectanalyser.chat.api;

import com.projectanalyser.chat.Citation;
import com.projectanalyser.chat.Conversation;
import com.projectanalyser.chat.StoredMessage;
import com.projectanalyser.tools.ToolInvocation;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record ConversationResponse(
        long id,
        long repositoryId,
        String title,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static ConversationResponse from(Conversation conversation) {
        return new ConversationResponse(
                conversation.id(),
                conversation.repositoryId(),
                conversation.title(),
                conversation.createdAt(),
                conversation.updatedAt());
    }

    /**
     * One persisted turn as the client sees it.
     *
     * The tool trace is part of the response rather than a debug extra: replaying
     * it above a reloaded answer is what stops an old conversation looking like
     * an oracle and keeps it looking like a derivation.
     */
    public record Message(
            long id,
            String role,
            String content,
            List<Citation> citations,
            List<ToolInvocation> toolCalls,
            BigDecimal costUsd,
            OffsetDateTime createdAt
    ) {
        public static Message from(StoredMessage message) {
            return new Message(
                    message.id(),
                    message.role(),
                    message.content(),
                    message.citations(),
                    message.toolTrace(),
                    message.costUsd(),
                    message.createdAt());
        }
    }
}
