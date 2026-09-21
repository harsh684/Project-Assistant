package com.projectanalyser.llm;

import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.Tool;

import java.util.List;

/**
 * One request to Claude, described in this application's terms.
 *
 * Callers assemble this rather than a {@code MessageCreateParams} so that
 * prompt caching, model routing and usage accounting stay inside
 * {@link ClaudeClient} and cannot be forgotten at a call site.
 *
 * @param cachedSystem system blocks, in order. The last one carries the cache
 *                     breakpoint, so everything before it must be byte-stable
 *                     across turns - put the repository map here and the user's
 *                     question in {@code messages}, never the other way round.
 * @param feature      the label this call is billed under in the usage ledger
 */
public record LlmCall(
        String model,
        long maxTokens,
        List<String> cachedSystem,
        List<MessageParam> messages,
        List<Tool> tools,
        Long userId,
        Long repositoryId,
        String feature
) {
    public static Builder builder(String feature) {
        return new Builder(feature);
    }

    public static final class Builder {
        private final String feature;
        private String model;
        private long maxTokens = 2048;
        private List<String> cachedSystem = List.of();
        private List<MessageParam> messages = List.of();
        private List<Tool> tools = List.of();
        private Long userId;
        private Long repositoryId;

        private Builder(String feature) {
            this.feature = feature;
        }

        public Builder model(String model) { this.model = model; return this; }
        public Builder maxTokens(long maxTokens) { this.maxTokens = maxTokens; return this; }
        public Builder cachedSystem(List<String> blocks) { this.cachedSystem = blocks; return this; }
        public Builder messages(List<MessageParam> messages) { this.messages = messages; return this; }
        public Builder tools(List<Tool> tools) { this.tools = tools; return this; }
        public Builder billTo(Long userId, Long repositoryId) {
            this.userId = userId;
            this.repositoryId = repositoryId;
            return this;
        }

        public LlmCall build() {
            return new LlmCall(model, maxTokens, cachedSystem, messages, tools,
                    userId, repositoryId, feature);
        }
    }
}
