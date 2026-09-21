package com.projectanalyser.ingestion;

import java.nio.file.Path;

/**
 * A file that survived filtering, with its contents already read.
 *
 * @param relativePath repository-relative, always forward-slashed so paths are
 *                     identical whether indexing ran on Windows or Linux
 */
public record ScannedFile(
        Path absolutePath,
        String relativePath,
        String language,
        String content,
        int loc,
        long sizeBytes,
        String contentSha,
        boolean isTest
) {}
