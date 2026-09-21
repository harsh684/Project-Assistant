package com.projectanalyser.ingestion;

import com.projectanalyser.repository.RepoStatus;
import com.projectanalyser.repository.SourceRepositoryStore;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits repository state transitions during a long-running ingestion.
 *
 * A separate bean rather than @Transactional methods on IngestionHandler,
 * because Spring's transaction advice lives on a proxy: a self-invocation
 * (this.setStatus(...)) bypasses the proxy entirely and the annotation silently
 * does nothing. Calling through an injected collaborator goes through the proxy,
 * so each transition really is its own committed transaction - which is what
 * makes progress visible to other connections while the job is still running.
 */
@Component
public class RepositoryStateWriter {

    private final SourceRepositoryStore repositories;

    public RepositoryStateWriter(SourceRepositoryStore repositories) {
        this.repositories = repositories;
    }

    @Transactional
    public void applyMetadata(long repositoryId, GitHubClient.RepoMetadata metadata) {
        repositories.findById(repositoryId).ifPresent(repository ->
                repository.applyRemoteMetadata(metadata.description(), metadata.defaultBranch(),
                        metadata.isPrivate(), metadata.sizeKb()));
    }

    @Transactional
    public void setStatus(long repositoryId, RepoStatus status) {
        repositories.findById(repositoryId).ifPresent(repository -> repository.markIndexing(status));
    }

    @Transactional
    public void markReady(long repositoryId, String sha, int fileCount, int totalLoc,
                          RepoMapBuilder.RepoMap map, String skippedSummary) {
        repositories.findById(repositoryId).ifPresent(repository ->
                repository.markReady(sha, fileCount, totalLoc, map.text(),
                        map.estimatedTokens(), skippedSummary));
    }

    @Transactional
    public void markFailed(long repositoryId, String message) {
        repositories.findById(repositoryId).ifPresent(repository ->
                repository.markFailed(message == null ? "Indexing failed." : message));
    }
}
