package com.projectanalyser.chat.api;

import com.projectanalyser.chat.Citation;
import com.projectanalyser.tools.ToolInvocation;

import java.math.BigDecimal;
import java.util.List;

/**
 * The SSE wire contract.
 *
 * Fixed in Phase 0 against a debug endpoint and honoured unchanged here, so the
 * frontend streaming code written then still works: {@code text_delta} and
 * {@code done}, plus the {@code tool_use} event the real endpoint adds.
 *
 * Payloads are JSON rather than bare text because SSE is line-oriented - a raw
 * payload containing a newline or a leading space gets mangled by the framing,
 * and code answers are full of both.
 */
public final class ChatEvents {

    private ChatEvents() {
    }

    /** Sent once, first, so the client can address the conversation before it ends. */
    public record Started(long conversationId) {}

    /** Emitted before the tool runs: the UI shows work in progress, not history. */
    public record ToolUse(String name, String argument) {}

    public record ToolResult(String name, boolean error, long durationMs) {

        public static ToolResult from(ToolInvocation invocation) {
            return new ToolResult(invocation.name(), invocation.error(), invocation.durationMs());
        }
    }

    public record TextDelta(String text) {}

    /**
     * @param cacheHit whether the repository map was served from the prompt cache.
     *                 Surfaced to the client on purpose: caching is the largest
     *                 cost lever in the system and it fails silently, so the only
     *                 way anyone notices it has stopped working is if something
     *                 keeps saying whether it worked
     */
    public record Done(
            long conversationId,
            long messageId,
            String reason,
            List<Citation> citations,
            BigDecimal costUsd,
            long inputTokens,
            long outputTokens,
            long cacheReadTokens,
            boolean cacheHit,
            boolean truncated,
            int iterations
    ) {}

    /** Terminal failure. Sent as an event rather than an HTTP status: by the time
     *  a tool loop fails the response is long since committed. */
    public record Failed(String message) {}
}
