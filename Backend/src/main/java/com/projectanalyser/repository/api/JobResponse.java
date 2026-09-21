package com.projectanalyser.repository.api;

import com.projectanalyser.jobs.Job;
import com.projectanalyser.jobs.JobStatus;
import com.projectanalyser.jobs.JobType;

import java.time.OffsetDateTime;

public record JobResponse(
        long id,
        JobType type,
        JobStatus status,
        String phase,
        int progressPct,
        int attempts,
        String errorMessage,
        OffsetDateTime createdAt,
        OffsetDateTime finishedAt
) {
    public static JobResponse from(Job job) {
        return new JobResponse(
                job.id(), job.type(), job.status(), job.phase(), job.progressPct(),
                job.attempts(), job.errorMessage(), job.createdAt(), job.finishedAt());
    }
}
