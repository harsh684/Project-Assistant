package com.projectanalyser.analysis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * How much each file has been changed lately, from git history.
 *
 * Churn is the other half of hot-file selection. Complexity alone points at the
 * gnarliest code in the repository, which is often a parser or a state machine
 * that is complicated for good reasons and has not been touched in three years.
 * Complexity multiplied by churn points instead at code that is both hard to
 * understand and under active change - which is where defects actually collect,
 * and where an expensive LLM review pays for itself.
 *
 * <p>Read with {@code git log --numstat} over a bounded number of commits.
 * Bounded because recency is the point: a file rewritten constantly in 2019 and
 * untouched since is not hot, and counting its edits would say otherwise.
 */
@Component
public class ChurnService {

    private static final Logger log = LoggerFactory.getLogger(ChurnService.class);

    private static final int TIMEOUT_SECONDS = 120;

    /**
     * Lines added plus removed per file, and how many commits touched it.
     *
     * @param linesChanged additions + deletions across the window
     * @param commits      how many distinct commits touched the file
     */
    public record Churn(int linesChanged, int commits) {

        /**
         * A single number for ranking.
         *
         * Commits are weighted, not just lines: twenty commits of three lines is
         * a file people keep coming back to, which is a stronger signal than one
         * commit that moved six hundred lines during a reformat.
         */
        public int score() {
            return linesChanged + commits * 10;
        }
    }

    /**
     * @param checkout a clone with history - a depth-1 clone yields one commit
     *                 and therefore no usable churn at all
     * @return churn by repository-relative path; empty when history is
     *         unavailable, which callers must treat as "rank on complexity
     *         alone" rather than as an error
     */
    public Map<String, Churn> forCheckout(Path checkout, int maxCommits) {
        Map<String, Churn> churn = new HashMap<>();

        List<String> command = List.of(
                "git", "log",
                "--max-count=" + maxCommits,
                "--numstat",
                "--no-merges",
                // A commit boundary marker that cannot appear in numstat output,
                // so commits can be counted without parsing dates or hashes.
                "--pretty=format:%x00commit");

        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(checkout.toFile())
                    .redirectErrorStream(true);
            Process process = builder.start();

            String output;
            try (var stream = process.getInputStream()) {
                output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                log.warn("git log timed out for {}; ranking on complexity alone", checkout);
                return Map.of();
            }
            if (process.exitValue() != 0) {
                log.warn("git log failed for {}; ranking on complexity alone", checkout);
                return Map.of();
            }
            parse(output, churn);

        } catch (IOException ex) {
            log.warn("Could not read git history from {}", checkout, ex);
            return Map.of();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Map.of();
        }

        log.debug("Churn computed for {} files over the last {} commits", churn.size(), maxCommits);
        return churn;
    }

    /**
     * numstat lines are {@code added \t removed \t path}.
     *
     * Binary files report "-" for both counts, and renames arrive as
     * {@code old => new}; both are skipped rather than guessed at, because a
     * wrong path here silently attributes churn to a file that does not exist.
     */
    private static void parse(String output, Map<String, Churn> churn) {
        for (String line : output.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.equals("\0commit") || trimmed.endsWith("commit")) {
                continue;
            }
            String[] parts = trimmed.split("\t");
            if (parts.length < 3) {
                continue;
            }
            if (parts[0].equals("-") || parts[1].equals("-")) {
                continue;
            }
            String path = parts[2].replace('\\', '/');
            if (path.contains("=>")) {
                continue;
            }
            try {
                int changed = Integer.parseInt(parts[0]) + Integer.parseInt(parts[1]);
                Churn existing = churn.get(path);
                churn.put(path, existing == null
                        ? new Churn(changed, 1)
                        : new Churn(existing.linesChanged() + changed, existing.commits() + 1));
            } catch (NumberFormatException ignored) {
                // Not a numstat row.
            }
        }
    }
}
