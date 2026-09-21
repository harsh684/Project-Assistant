package com.projectanalyser.ingestion.parser;

import com.projectanalyser.ingestion.ScannedFile;

public interface SourceParser {

    /**
     * Extracts symbols, chunk boundaries and imports.
     *
     * Implementations must not throw for an unparseable file: a single malformed
     * source file cannot be allowed to fail the indexing of an entire repository.
     * Degrade instead.
     */
    ParsedFile parse(ScannedFile file);
}
