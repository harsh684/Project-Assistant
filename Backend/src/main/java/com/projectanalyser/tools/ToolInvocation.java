package com.projectanalyser.tools;

import java.util.List;

/**
 * One tool call, as it happened.
 *
 * Persisted with the message and replayed above the answer in the UI. Keeping
 * the trace is what turns "the model said so" into "here is the path it took",
 * and it is also the only way to debug a wrong answer after the fact - without
 * it, all that survives is prose that sounds equally confident either way.
 *
 * @param argument  the short display form shown in the live trace
 * @param resultChars size of what came back, which is the cheapest proxy for
 *                    "did this call actually find anything"
 */
public record ToolInvocation(
        String name,
        String argument,
        boolean error,
        long durationMs,
        int resultChars,
        List<String> citations
) {}
