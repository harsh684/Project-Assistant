package com.projectanalyser.testgen;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.jobs.JobContext;
import com.projectanalyser.jobs.JobHandler;
import com.projectanalyser.jobs.JobType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Generates a test suite per selected file.
 *
 * <p>Fans out rather than generating once for both: framework detection, the
 * style exemplar and the destination path are all chosen per file. A monorepo
 * can hold a Spring service and a React screen, and handing either one the
 * other's conventions produces two files that are wrong in different ways.
 *
 * <p>A file that fails does not fail the run. Two targets were selected because
 * both were wanted, and losing the second because the first had no recognisable
 * framework helps nobody.
 */
@Component
public class TestGenerationHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(TestGenerationHandler.class);

    private final CodeQueryStore code;
    private final FrameworkDetector detector;
    private final TestPathResolver pathResolver;
    private final TestGenerator generator;
    private final TestStore store;

    public TestGenerationHandler(CodeQueryStore code,
                                 FrameworkDetector detector,
                                 TestPathResolver pathResolver,
                                 TestGenerator generator,
                                 TestStore store) {
        this.code = code;
        this.detector = detector;
        this.pathResolver = pathResolver;
        this.generator = generator;
        this.store = store;
    }

    @Override
    public JobType type() {
        return JobType.GENERATE_TESTS;
    }

    @Override
    public void handle(JobContext context) {
        long repositoryId = requireRepositoryId(context);

        long runId = store.latestRunningId(repositoryId)
                .orElseThrow(() -> new IllegalStateException(
                        "No pending test run for repository " + repositoryId));

        TestRun run = store.find(runId).orElseThrow(() -> NotFoundException.repository(repositoryId));
        List<String> targets = run.targetPaths();

        try {
            List<SourceFileSummary> allFiles = code.listFiles(repositoryId);
            int done = 0;

            for (String targetPath : targets) {
                context.progress("generating %d/%d".formatted(done + 1, targets.size()),
                        10 + (int) (80.0 * done / Math.max(1, targets.size())));

                // The user comes off the run row, not from memory: a job that
                // survives a restart has to know who to bill without the process
                // that queued it still being alive.
                generateOne(repositoryId, runId, targetPath, allFiles, run.userId());
                done++;
            }

            store.complete(runId);
            context.progress("done", 100);
            log.info("Generated tests for {} file(s) in repository {}", targets.size(), repositoryId);

        } catch (RuntimeException ex) {
            store.fail(runId, describe(ex));
            throw ex;
        }
    }

    /**
     * One target. Failures here are recorded against that file and do not
     * propagate - the other target is still worth producing.
     */
    private void generateOne(long repositoryId, long runId, String targetPath,
                             List<SourceFileSummary> allFiles, Long userId) {
        Optional<SourceFileContent> target;
        try {
            target = code.readFile(repositoryId, RepoPath.of(targetPath));
        } catch (RuntimeException ex) {
            store.saveSuite(runId, repositoryId, targetPath, "unknown", "", "", List.of(),
                    "That path is not valid for this repository.");
            return;
        }
        if (target.isEmpty()) {
            store.saveSuite(runId, repositoryId, targetPath, "unknown", "", "", List.of(),
                    "This file is not in the index, so there was nothing to read.");
            return;
        }

        FrameworkProfile profile = detector.detect(repositoryId, targetPath);
        if (!profile.isUsable()) {
            // Refused rather than guessed at. A test file for a framework nobody
            // identified is unlikely to run and certain to mislead.
            store.saveSuite(runId, repositoryId, targetPath, "unknown", "", "", List.of(),
                    "No framework could be identified for this file, so no test was written. "
                            + "Add a manifest the detector recognises, or select a file in a "
                            + "part of the repository that has one.");
            return;
        }

        TestPathResolver.Resolution destination =
                pathResolver.resolve(targetPath, profile, allFiles);

        try {
            TestGenerator.Suite suite = generator.generate(
                    repositoryId, userId, target.get(), profile, destination, allFiles);

            store.saveSuite(runId, repositoryId, targetPath, profile.label(),
                    suite.isEmpty() ? "" : destination.path(),
                    suite.code(),
                    suite.cases().stream()
                            .map(c -> new TestRun.TestCase(c.name(), c.covers()))
                            .toList(),
                    notesFor(suite, profile, destination));

        } catch (RuntimeException ex) {
            log.warn("Generation failed for {}", targetPath, ex);
            store.saveSuite(runId, repositoryId, targetPath, profile.label(), "", "", List.of(),
                    "Generation failed for this file: " + describe(ex));
        }
    }

    /**
     * Notes carry the provenance as well as the model's commentary.
     *
     * A reader deciding whether to trust a generated file wants to know what the
     * detector concluded and why, especially when it guessed.
     */
    private static String notesFor(TestGenerator.Suite suite,
                                   FrameworkProfile profile,
                                   TestPathResolver.Resolution destination) {
        StringBuilder notes = new StringBuilder();
        if (suite.notes() != null && !suite.notes().isBlank()) {
            notes.append(suite.notes()).append("\n\n");
        }
        notes.append("Detected ").append(profile.label())
                .append(" (").append(profile.confidence().name().toLowerCase(java.util.Locale.ROOT))
                .append(")");
        if (!profile.evidence().isEmpty()) {
            notes.append(": ").append(String.join("; ", profile.evidence()));
        }
        notes.append(".\nTest path ").append(destination.learned() ? "learned - " : "by convention - ")
                .append(destination.convention()).append('.');
        return notes.toString();
    }

    private static long requireRepositoryId(JobContext context) {
        Long id = context.repositoryId();
        if (id == null) {
            throw new IllegalStateException("Test job " + context.jobId() + " has no repository");
        }
        return id;
    }

    private static String describe(RuntimeException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }
}
