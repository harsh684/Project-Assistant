package com.projectanalyser.llm;

import com.projectanalyser.tools.ToolInvocation;

import java.math.BigDecimal;
import java.util.List;

/**
 * What a completed tool loop produced, including what it cost.
 *
 * @param cacheHit true when the repository map was read from cache rather than
 *                 re-sent. Carried all the way out to the client because prompt
 *                 caching fails silently - a one-byte change to the cached block
 *                 means paying full price forever with nothing in the response
 *                 to indicate it. Surfacing the flag is how that gets noticed
 * @param truncated the loop hit an iteration or token ceiling and wound down
 *                  early, so the answer was written with less than the model
 *                  wanted. Shown to the user rather than hidden
 */
public record ToolLoopResult(
        String answer,
        TokenUsage usage,
        BigDecimal costUsd,
        List<ToolInvocation> trace,
        String stopReason,
        int iterations,
        boolean truncated,
        boolean cacheHit
) {}
