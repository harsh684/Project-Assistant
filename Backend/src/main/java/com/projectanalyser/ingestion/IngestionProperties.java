package com.projectanalyser.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param workDir        where repositories are checked out; wiped per job
 * @param cloneTimeout   hard ceiling on the git subprocess
 * @param maxRepoSizeKb  refuse anything larger, checked before cloning
 * @param maxFiles       refuse anything with more indexable files than this
 * @param maxFileBytes   skip individual files larger than this
 * @param maxFileLines   skip individual files longer than this
 * @param repoMapTokenBudget the repo map must fit inside a cacheable prompt block
 */
@ConfigurationProperties(prefix = "ingestion")
public record IngestionProperties(
        String workDir,
        Duration cloneTimeout,
        long maxRepoSizeKb,
        int maxFiles,
        long maxFileBytes,
        int maxFileLines,
        int repoMapTokenBudget
) {}
