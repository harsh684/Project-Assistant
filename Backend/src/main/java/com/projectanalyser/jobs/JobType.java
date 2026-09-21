package com.projectanalyser.jobs;

public enum JobType {
    /** Clone, filter, parse, embed and build the repository map. */
    INGEST_REPOSITORY,
    /** Static analysis followed by an LLM review pass. */
    ANALYSE_REPOSITORY,
    /** Generate and execute tests for selected files. */
    GENERATE_TESTS
}
