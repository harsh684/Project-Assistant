package com.projectanalyser.repository.api;

import com.projectanalyser.code.LanguageShare;
import com.projectanalyser.repository.RepoStatus;
import com.projectanalyser.repository.SourceRepository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The API's view of a repository.
 *
 * A dedicated response record rather than the entity: serialising entities
 * directly couples the wire format to the schema and leaks columns (owner_id,
 * the repo map's full text) that no client should receive.
 */
public record RepositoryResponse(
        Long id,
        String fullName,
        String description,
        String defaultBranch,
        boolean isPrivate,
        RepoStatus status,
        String indexedSha,
        Integer fileCount,
        Integer totalLoc,
        List<LanguageShare> languages,
        /**
         * Null until Phase 3 computes one. Deliberately not defaulted to zero:
         * a score of 0 reads as "this code is terrible" rather than "nobody has
         * looked yet", and those are very different things to tell someone.
         */
        Integer healthScore,
        String skippedSummary,
        String errorMessage,
        OffsetDateTime lastIndexedAt,
        OffsetDateTime createdAt
) {
    public static RepositoryResponse from(SourceRepository repository) {
        return from(repository, List.of());
    }

    public static RepositoryResponse from(SourceRepository repository, List<LanguageShare> languages) {
        return new RepositoryResponse(
                repository.getId(),
                repository.getFullName(),
                repository.getDescription(),
                repository.getDefaultBranch(),
                repository.isPrivate(),
                repository.getStatus(),
                repository.getIndexedSha(),
                repository.getFileCount(),
                repository.getTotalLoc(),
                languages,
                null,
                repository.getSkippedSummary(),
                repository.getErrorMessage(),
                repository.getLastIndexedAt(),
                repository.getCreatedAt());
    }
}
