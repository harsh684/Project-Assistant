package com.projectanalyser.tools;

import java.util.List;

/**
 * What a tool hands back to the model.
 *
 * @param text      the tool_result body the model reads
 * @param error     true marks the result {@code is_error}, which tells the model
 *                  the call failed without ending the turn. A tool that throws
 *                  kills the conversation; a tool that returns an error lets the
 *                  model correct itself and try a different path, which is what
 *                  it usually does
 * @param citations file:line ranges this call surfaced, used to build the
 *                  message's citation list even when the model forgets to quote
 *                  them in its prose
 */
public record ToolOutput(String text, boolean error, List<String> citations) {

    public static ToolOutput ok(String text) {
        return new ToolOutput(text, false, List.of());
    }

    public static ToolOutput ok(String text, List<String> citations) {
        return new ToolOutput(text, false, citations);
    }

    /**
     * A failure the model should act on.
     *
     * The message is written for the model, not for a log: it says what went
     * wrong and what to do instead, because the next thing that happens is the
     * model reading it and choosing its next call.
     */
    public static ToolOutput failed(String message) {
        return new ToolOutput(message, true, List.of());
    }
}
