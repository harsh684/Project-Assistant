package com.projectanalyser.analysis;

import com.projectanalyser.common.error.ConflictException;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.jobs.Job;
import com.projectanalyser.jobs.JobService;
import com.projectanalyser.jobs.JobType;
import com.projectanalyser.repository.RepoStatus;
import com.projectanalyser.repository.RepositoryService;
import com.projectanalyser.repository.SourceRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class AnalysisService {

    private final RepositoryService repositories;
    private final AnalysisStore store;
    private final JobService jobs;

    public AnalysisService(RepositoryService repositories, AnalysisStore store, JobService jobs) {
        this.repositories = repositories;
        this.store = store;
        this.jobs = jobs;
    }

    /**
     * Queues an analysis.
     *
     * The partial unique index on active jobs refuses a second run for the same
     * repository, so a double-click on the button is a 409 rather than two runs
     * competing to write the same findings.
     */
    public Job start(long userId, long repositoryId) {
        SourceRepository repository = repositories.require(userId, repositoryId);
        requireIndexed(repository);

        // The run row is written before the job is enqueued, because the handler
        // reads the owner from it - and an unowned run spends money nobody's
        // budget ever sees.
        store.start(repositoryId, userId);
        return jobs.enqueue(JobType.ANALYSE_REPOSITORY, repositoryId);
    }

    public Optional<AnalysisRun> latest(long userId, long repositoryId) {
        repositories.require(userId, repositoryId);
        return store.latest(repositoryId);
    }

    /** Findings of the latest run, or empty when nothing has been analysed yet. */
    public List<Finding> findings(long userId, long repositoryId) {
        repositories.require(userId, repositoryId);
        return store.latest(repositoryId)
                .map(run -> store.findings(run.id()))
                .orElseGet(List::of);
    }

    public AnalysisRun requireRun(long userId, long repositoryId, long runId) {
        repositories.require(userId, repositoryId);
        AnalysisRun run = store.find(runId)
                .orElseThrow(() -> new NotFoundException("No analysis run with id " + runId));
        if (run.repositoryId() != repositoryId) {
            throw new NotFoundException("No analysis run with id " + runId);
        }
        return run;
    }

    private static void requireIndexed(SourceRepository repository) {
        if (repository.getStatus() == RepoStatus.READY) {
            return;
        }
        // 409, not 404: the repository exists and the request is well formed, it
        // simply has nothing to analyse yet - a wait, not a fix.
        throw new ConflictException(repository.getStatus() == RepoStatus.FAILED
                ? "Indexing failed for this repository, so there is nothing to analyse."
                : "This repository is still being indexed (" + repository.getStatus()
                        + "). Analysis becomes available when indexing finishes.");
    }
}
