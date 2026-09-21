package com.projectanalyser.chat;

import java.time.OffsetDateTime;

public record Conversation(
        long id,
        long repositoryId,
        long userId,
        String title,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {}
