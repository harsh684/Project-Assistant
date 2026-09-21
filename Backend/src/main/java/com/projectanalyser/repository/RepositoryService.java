package com.projectanalyser.repository;

import com.projectanalyser.common.error.ConflictException;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.jobs.Job;
import com.projectanalyser.jobs.JobService;
import com.projectanalyser.jobs.JobType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class RepositoryService {

    private static final Logger log = LoggerFactory.getLogger(RepositoryService.class);

    private final SourceRepositoryStore store;
    private final JobService jobs;

    public RepositoryService(SourceRepositoryStore store, JobService jobs) {
        this.store = store;
        this.jobs = jobs;
    }

    /**
     * Registers a repository and queues it for indexing.
     *
     * The row is committed before the job is enqueued because the job's foreign
     * key points at it; enqueueing first would fail, and doing both in one
     * transaction would let a worker claim the job before the repository row is
     * visible to other connections.
     */
    @Transactional
    public SourceRepository add(Long ownerId, String url) {
        GitHubRepoRef ref = GitHubRepoRef.parse(url);

        store.findByOwnerIdAndFullName(ownerId, ref.fullName()).ifPresent(existing -> {
            throw new ConflictException(ref.fullName() + " is already connected.");
        });

        SourceRepository repository = store.saveAndFlush(new SourceRepository(ownerId, ref));
        Job job = jobs.enqueue(JobType.INGEST_REPOSITORY, repository.getId());
        log.info("Repository {} registered as id {} with ingestion job {}",
                ref.fullName(), repository.getId(), job.id());
        return repository;
    }

    @Transactional(readOnly = true)
    public List<SourceRepository> list(Long ownerId) {
        return store.findByOwnerIdOrderByCreatedAtDesc(ownerId);
    }

    /**
     * Ownership is part of the lookup, not a check after it. A missing row and a
     * row belonging to someone else both produce 404, so the API never reveals
     * that another user's repository exists.
     */
    @Transactional(readOnly = true)
    public SourceRepository require(Long ownerId, Long repositoryId) {
        return store.findByIdAndOwnerId(repositoryId, ownerId)
                .orElseThrow(() -> NotFoundException.repository(repositoryId));
    }

    @Transactional
    public void delete(Long ownerId, Long repositoryId) {
        SourceRepository repository = require(ownerId, repositoryId);
        // Files, symbols, chunks and jobs all cascade from the database side.
        store.delete(repository);
        log.info("Repository {} deleted", repository.getFullName());
    }

    @Transactional
    public Job reindex(Long ownerId, Long repositoryId) {
        SourceRepository repository = require(ownerId, repositoryId);
        return jobs.enqueue(JobType.INGEST_REPOSITORY, repository.getId());
    }
}
