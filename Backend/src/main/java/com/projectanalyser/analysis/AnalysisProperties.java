package com.projectanalyser.analysis;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param toolTimeout     ceiling for any one tool inside the sidecar
 * @param requestTimeout  ceiling for the whole /analyse call. Must exceed
 *                        toolTimeout, or the caller gives up while the tools
 *                        are still working and the run reports a failure that
 *                        did not happen
 * @param maxFiles        files sent to the sidecar. The payload is every file's
 *                        text, so this bounds a request that would otherwise
 *                        grow with the repository
 * @param historyDepth    commits fetched for churn. Recency is the point, so
 *                        this is deliberately not "all"
 * @param hotFiles        how many files the LLM pass reviews. The single
 *                        largest cost lever in this phase
 * @param llmPassEnabled  whether to run the LLM pass at all. Off leaves a
 *                        complete, useful deterministic report
 */
@ConfigurationProperties(prefix = "analysis")
public record AnalysisProperties(
        Duration toolTimeout,
        Duration requestTimeout,
        int maxFiles,
        int historyDepth,
        int hotFiles,
        boolean llmPassEnabled,
        int llmMaxFileLines
) {
    public AnalysisProperties {
        if (requestTimeout.compareTo(toolTimeout) <= 0) {
            // Caught at startup rather than as a mystifying read timeout twenty
            // minutes into the first analysis of a large repository.
            throw new IllegalArgumentException(
                    "analysis.request-timeout (%s) must exceed analysis.tool-timeout (%s)"
                            .formatted(requestTimeout, toolTimeout));
        }
    }
}
