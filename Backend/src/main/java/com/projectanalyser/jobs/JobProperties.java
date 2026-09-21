package com.projectanalyser.jobs;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param concurrency    how many jobs may run at once on this instance
 * @param pollInterval   how long a worker waits after finding no work
 * @param retryBackoff   base delay before a failed job becomes claimable again
 * @param stuckAfter     a RUNNING job untouched for this long is considered abandoned
 */
@ConfigurationProperties(prefix = "jobs")
public record JobProperties(
        int concurrency,
        Duration pollInterval,
        Duration retryBackoff,
        Duration stuckAfter
) {
    public JobProperties {
        if (concurrency < 1) {
            throw new IllegalArgumentException("jobs.concurrency must be at least 1");
        }
    }
}
