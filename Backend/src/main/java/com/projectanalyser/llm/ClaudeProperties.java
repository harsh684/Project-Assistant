package com.projectanalyser.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Model IDs are configuration, not constants, because Architecture.md routes
 * different jobs to different models: Haiku for high-volume summarisation,
 * Sonnet for chat and test generation, Opus for deep analysis.
 */
@ConfigurationProperties(prefix = "claude")
public record ClaudeProperties(
        String apiKey,
        String chatModel,
        String fastModel,
        long maxTokens
) {
}
