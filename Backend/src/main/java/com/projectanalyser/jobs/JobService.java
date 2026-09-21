package com.projectanalyser.jobs;

import com.projectanalyser.common.error.ConflictException;
import com.projectanalyser.common.error.NotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The API other packages use to schedule work. Nothing outside this package
 * should touch {@link JobStore} directly.
 */
@Service
public class JobService {

    private final JobStore store;

    public JobService(JobStore store) {
        this.store = store;
    }

    /**
     * Schedules a job, refusing if one of the same type is already in flight for
     * the repository.
     *
     * The guard is the partial unique index, not a read-then-write check: two
     * concurrent requests would both pass a check and both insert. Catching the
     * constraint violation is the only version of this that is actually correct.
     */
    public Job enqueue(JobType type, Long repositoryId) {
        try {
            return store.enqueue(type, repositoryId);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    "A " + type + " job is already queued or running for this repository.");
        }
    }

    public Job requireById(long jobId) {
        return store.findById(jobId)
                .orElseThrow(() -> new NotFoundException("No job with id " + jobId));
    }

    public List<Job> forRepository(long repositoryId) {
        return store.findByRepository(repositoryId);
    }
}
