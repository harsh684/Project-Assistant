package com.projectanalyser.code;

/** One row of the file tree. Deliberately without content - the tree is listed far more often than it is read. */
public record SourceFileSummary(
        long id,
        String path,
        String language,
        int loc,
        int sizeBytes,
        boolean isTest
) {}
