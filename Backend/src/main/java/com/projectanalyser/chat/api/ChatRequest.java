package com.projectanalyser.chat.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param conversationId continue an existing conversation, or null to start one.
 *                       Letting the first question create the conversation means
 *                       the UI never has to make two calls to ask one thing
 */
public record ChatRequest(
        @NotBlank(message = "Ask a question.")
        @Size(max = 8000, message = "That question is too long.")
        String message,

        Long conversationId
) {}
