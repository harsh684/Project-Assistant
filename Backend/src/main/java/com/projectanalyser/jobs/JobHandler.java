package com.projectanalyser.jobs;

/**
 * Implement once per {@link JobType}. Discovered by Spring and dispatched to by
 * {@link JobWorker}; handlers never poll or claim work themselves.
 *
 * Contract: throwing marks the attempt failed and schedules a retry if attempts
 * remain. Returning normally marks the job succeeded. Handlers must therefore be
 * safe to run more than once - the ingestion handler achieves this by deleting
 * any partial index for the repository before it starts.
 */
public interface JobHandler {

    JobType type();

    void handle(JobContext context) throws Exception;
}
