package com.projectanalyser.testgen;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * One generation run, over one or two target files.
 *
 * @param generated one suite per target. A run fans out because framework
 *                  detection and the style exemplar are chosen per file - a
 *                  controller and a React module do not share a test shape
 */
public record TestRun(
        long id,
        long repositoryId,
        Long userId,
        Status status,
        List<String> targetPaths,
        List<GeneratedSuite> generated,
        String errorMessage,
        OffsetDateTime createdAt,
        OffsetDateTime finishedAt
) {
    public enum Status { RUNNING, COMPLETE, FAILED }

    /**
     * @param executed false is a first-class outcome, not a failure. Execution
     *                 needs a Docker daemon and prebuilt runner images per
     *                 language; where those are absent the suite is still
     *                 generated and the UI says plainly that it was not run
     * @param notes    the model's own commentary, including why a file was not
     *                 worth testing
     */
    public record GeneratedSuite(
            long id,
            String targetPath,
            String framework,
            String testPath,
            String code,
            List<TestCase> cases,
            boolean executed,
            boolean passed,
            String output,
            int repairAttempts,
            String notes
    ) {}

    public record TestCase(String name, String covers) {}
}
