package com.projectanalyser.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param maxToolIterations tool-loop ceiling. Twelve is generous for a question
 *                          about one repository and tight enough that a model
 *                          stuck in a read-the-same-file loop costs cents
 * @param maxLoopTokens     cumulative ceiling across the loop's turns, which is
 *                          the limit that binds on a large repository where every
 *                          iteration is legitimate but expensive
 * @param seedChunks        retrieved chunks placed in the first user message.
 *                          Seeding beats making the model search for the obvious:
 *                          most questions are answered from this context plus one
 *                          or two confirming reads
 * @param historyTurns      prior messages replayed into a follow-up question
 * @param maxQuestionChars  input ceiling, enforced before anything is billed
 */
@ConfigurationProperties(prefix = "chat")
public record ChatProperties(
        int maxToolIterations,
        long maxLoopTokens,
        int seedChunks,
        int historyTurns,
        int maxQuestionChars
) {
    public ChatProperties {
        if (maxToolIterations < 1) {
            throw new IllegalArgumentException("chat.max-tool-iterations must be at least 1");
        }
    }
}
