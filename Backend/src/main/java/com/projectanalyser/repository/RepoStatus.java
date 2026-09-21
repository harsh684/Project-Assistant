package com.projectanalyser.repository;

public enum RepoStatus {
    PENDING,
    CLONING,
    FILTERING,
    PARSING,
    EMBEDDING,
    READY,
    FAILED;

    public boolean isIndexing() {
        return this != READY && this != FAILED;
    }
}
