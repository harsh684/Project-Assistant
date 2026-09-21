package com.projectanalyser.llm;

import com.projectanalyser.tools.ToolContext;

import java.util.List;

/**
 * One agentic turn: everything needed to answer a question, and the ceilings it
 * must stay inside.
 *
 * The two limits are not redundant. {@code maxIterations} stops a model that has
 * got into a loop - reading the same file, searching for the same string -
 * which it does cheaply and forever. {@code maxCumulativeTokens} stops a model
 * that is making genuine progress through an enormous repository and would
 * spend a dollar doing it. Either alone leaves one of those unhandled.
 *
 * @param systemInstructions block 1 of the system prompt. Must be identical on
 *                           every request or prompt caching stops working
 * @param repoMap            block 2, the cached one. Stable per repository
 * @param history            prior turns of this conversation, oldest first
 * @param userContent        the question plus its seeded retrieval context
 */
public record ToolLoopRequest(
        String feature,
        Long userId,
        ToolContext toolContext,
        String systemInstructions,
        String repoMap,
        List<ConversationTurn> history,
        String userContent,
        int maxIterations,
        long maxCumulativeTokens
) {
    /** A previous message in this conversation, flattened to text. */
    public record ConversationTurn(boolean fromUser, String text) {}
}
