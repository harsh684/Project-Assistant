package com.projectanalyser.testgen;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.common.error.BadRequestException;
import com.projectanalyser.common.error.ConflictException;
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
public class TestGenerationService {

    /**
     * Architecture.md S9.2. Enforced here rather than only in the UI, because
     * the limit is a cost ceiling and a client-side check is a suggestion.
     */
    public static final int MAX_TARGETS = 2;

    private final RepositoryService repositories;
    private final CodeQueryStore code;
    private final TestStore store;
    private final JobService jobs;

    public TestGenerationService(RepositoryService repositories,
                                 CodeQueryStore code,
                                 TestStore store,
                                 JobService jobs) {
        this.repositories = repositories;
        this.code = code;
        this.store = store;
        this.jobs = jobs;
    }

    public Job start(long userId, long repositoryId, List<String> targetPaths) {
        SourceRepository repository = repositories.require(userId, repositoryId);
        requireIndexed(repository);

        List<String> cleaned = validate(repositoryId, targetPaths);

        // The row is written before the job is enqueued, because the handler
        // reads its targets from it. Enqueueing first would race a worker that
        // picks the job up before the run exists.
        store.start(repositoryId, userId, cleaned);
        return jobs.enqueue(JobType.GENERATE_TESTS, repositoryId);
    }

    public Optional<TestRun> latest(long userId, long repositoryId) {
        repositories.require(userId, repositoryId);
        return store.latest(repositoryId);
    }

    /* ---------------------------------------------------------------- guts */

    private List<String> validate(long repositoryId, List<String> targetPaths) {
        if (targetPaths == null || targetPaths.isEmpty()) {
            throw new BadRequestException("Select at least one file to generate tests for.");
        }
        List<String> distinct = targetPaths.stream()
                .filter(path -> path != null && !path.isBlank())
                .map(String::strip)
                .distinct()
                .toList();

        if (distinct.size() > MAX_TARGETS) {
            throw new BadRequestException(
                    "Generate tests for at most " + MAX_TARGETS + " files at a time. "
                            + "Each one gets its own context and its own model call, and the "
                            + "limit is what keeps that affordable.");
        }
        for (String path : distinct) {
            RepoPath validated = RepoPath.of(path);
            if (code.readFile(repositoryId, validated).isEmpty()) {
                throw new BadRequestException("No indexed file at " + validated.value() + ".");
            }
        }
        return distinct;
    }

    private static void requireIndexed(SourceRepository repository) {
        if (repository.getStatus() == RepoStatus.READY) {
            return;
        }
        throw new ConflictException(repository.getStatus() == RepoStatus.FAILED
                ? "Indexing failed for this repository, so there is nothing to generate against."
                : "This repository is still being indexed (" + repository.getStatus()
                        + "). Test generation becomes available when indexing finishes.");
    }
}
