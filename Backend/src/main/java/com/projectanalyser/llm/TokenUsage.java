package com.projectanalyser.llm;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.Usage;

/**
 * Token counts for one API call.
 *
 * {@code cacheReadTokens} is the number that matters: prompt caching fails
 * silently - change the cached block by one byte and you simply pay full price
 * with no warning - so the only way to know it works is to read this back and
 * assert it is non-zero on the second turn.
 */
public record TokenUsage(
        long inputTokens,
        long outputTokens,
        long cacheReadTokens,
        long cacheWriteTokens
) {
    public static final TokenUsage NONE = new TokenUsage(0, 0, 0, 0);

    public static TokenUsage from(Message message) {
        Usage usage = message.usage();
        return new TokenUsage(
                usage.inputTokens(),
                usage.outputTokens(),
                usage.cacheReadInputTokens().orElse(0L),
                usage.cacheCreationInputTokens().orElse(0L));
    }

    /** Accumulates across the turns of a tool loop. */
    public TokenUsage plus(TokenUsage other) {
        return new TokenUsage(
                inputTokens + other.inputTokens,
                outputTokens + other.outputTokens,
                cacheReadTokens + other.cacheReadTokens,
                cacheWriteTokens + other.cacheWriteTokens);
    }

    public long totalTokens() {
        return inputTokens + outputTokens + cacheReadTokens + cacheWriteTokens;
    }
}
