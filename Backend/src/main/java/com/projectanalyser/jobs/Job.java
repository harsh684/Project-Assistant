package com.projectanalyser.jobs;

import java.time.OffsetDateTime;

/**
 * A unit of background work.
 *
 * A record rather than a JPA entity: jobs are claimed with a single atomic
 * UPDATE ... RETURNING, which an ORM's dirty-checking lifecycle would only get
 * in the way of.
 */
public record Job(
        long id,
        JobType type,
        Long repositoryId,
        JobStatus status,
        String phase,
        int progressPct,
        int attempts,
        int maxAttempts,
        String errorMessage,
        String workerId,
        OffsetDateTime createdAt,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt
) {
    public boolean canRetry() {
        return attempts < maxAttempts;
    }
}
