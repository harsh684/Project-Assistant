package com.projectanalyser.ingestion.parser;

/**
 * @param symbolName the enclosing symbol, if the chunk came from one. Used to
 *                   link the chunk back to its declaration after both are saved.
 */
public record ParsedChunk(
        String content,
        int startLine,
        int endLine,
        String symbolName
) {
    /**
     * Rough token estimate. Four characters per token is close enough for budget
     * decisions on source code; exact counting would mean shipping a tokenizer
     * for a number only used to decide what fits.
     */
    public int estimatedTokens() {
        return Math.max(1, content.length() / 4);
    }
}
