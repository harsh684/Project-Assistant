package com.projectanalyser.chat;

import com.projectanalyser.llm.TokenUsage;
import com.projectanalyser.tools.ToolInvocation;

import java.math.BigDecimal;
import java.util.List;

/**
 * A completed answer, with the accounting attached.
 *
 * Cost and cache state travel with the answer rather than living only in the
 * log because they are the numbers that decide whether this feature is viable
 * to run, and a number nobody looks at is a number that surprises you at the end
 * of the month.
 */
public record ChatAnswer(
        long conversationId,
        long messageId,
        String content,
        List<Citation> citations,
        List<ToolInvocation> toolTrace,
        BigDecimal costUsd,
        TokenUsage usage,
        boolean cacheHit,
        boolean truncated,
        String stopReason,
        int iterations
) {}
