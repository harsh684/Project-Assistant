package com.projectanalyser.ingestion;

import com.projectanalyser.common.error.ExternalServiceException;
import com.projectanalyser.repository.GitHubRepoRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Shallow-clones a repository into a scratch directory.
 *
 * Shells out to git rather than using JGit: a depth-1 clone through the native
 * client is markedly faster on large repositories, and it avoids an 8 MB
 * dependency for one operation. Arguments are passed as an array, never through
 * a shell, and the URL is built from an already-validated {@link GitHubRepoRef},
 * so there is no command injection surface.
 */
@Component
public class GitCloneService {

    private static final Logger log = LoggerFactory.getLogger(GitCloneService.class);

    public record Checkout(Path path, String headSha) {}

    private final IngestionProperties properties;

    public GitCloneService(IngestionProperties properties) {
        this.properties = properties;
    }

    /** Depth-1: the fastest way to get the current contents, with no history. */
    public Checkout shallowClone(GitHubRepoRef ref, String branch, String accessToken, long repositoryId)
            throws IOException, InterruptedException {
        return clone(ref, branch, accessToken, repositoryId, 1, "index");
    }

    /**
     * A clone deep enough to read recent history from.
     *
     * Analysis needs {@code git log --numstat} for churn, and a depth-1 clone
     * has exactly one commit - so churn comes out empty and hot-file selection
     * silently degrades to ranking on complexity alone. Bounded rather than
     * full, because only recent history is wanted and a full clone of a large
     * repository is minutes of transfer for data that would be discarded.
     */
    public Checkout cloneWithHistory(GitHubRepoRef ref, String branch, String accessToken,
                                     long repositoryId, int depth)
            throws IOException, InterruptedException {
        return clone(ref, branch, accessToken, repositoryId, Math.max(1, depth), "analysis");
    }

    private Checkout clone(GitHubRepoRef ref, String branch, String accessToken,
                           long repositoryId, int depth, String purpose)
            throws IOException, InterruptedException {

        // Absolute, not relative. git is invoked with the work directory as its
        // cwd, so a relative target ("./.work/1-owner-repo") would resolve a
        // second time against it and clone into .work/.work/1-owner-repo - after
        // which rev-parse, run against the path we expected, fails with "the
        // directory name is invalid" and the retry finds a non-empty destination.
        Path root = Path.of(properties.workDir()).toAbsolutePath().normalize();
        // The purpose is in the directory name so an analysis running while an
        // ingestion is in flight cannot delete the checkout out from under it.
        Path target = root.resolve(repositoryId + "-" + purpose + "-" + ref.slug());
        deleteRecursively(target);
        Files.createDirectories(root);

        String url = ref.httpsCloneUrl();
        if (accessToken != null && !accessToken.isBlank()) {
            // Token-in-URL is the documented way to authenticate a non-interactive
            // clone. It must never be logged - see redact() below.
            url = "https://x-access-token:" + accessToken + "@github.com/"
                    + ref.owner() + "/" + ref.name() + ".git";
        }

        List<String> command = new ArrayList<>(List.of(
                "git", "clone",
                "--depth", String.valueOf(depth),
                "--single-branch",
                "--no-tags",
                "--config", "core.longpaths=true"));
        if (branch != null && !branch.isBlank()) {
            command.add("--branch");
            command.add(branch);
        }
        command.add(url);
        command.add(target.toString());

        run(command, root, ref);
        String sha = capture(List.of("git", "rev-parse", "HEAD"), target, ref).trim();

        log.info("Cloned {} at {} into {}", ref.fullName(), shortSha(sha), target);
        return new Checkout(target, sha);
    }

    public void cleanUp(Path path) {
        try {
            deleteRecursively(path);
        } catch (IOException | RuntimeException ex) {
            // A leftover scratch directory is untidy, not broken. Never fail a
            // completed job because cleanup did not work.
            //
            // RuntimeException is caught as well as IOException, and that matters:
            // this runs in a finally block, so an exception escaping here replaces
            // whatever the job was actually doing - a failing embedding call got
            // reported as a file-deletion error, and a successful ingestion would
            // have been marked failed.
            log.warn("Could not remove working directory {}", path, ex);
        }
    }

    private void run(List<String> command, Path workingDir, GitHubRepoRef ref)
            throws IOException, InterruptedException {
        capture(command, workingDir, ref);
    }

    private String capture(List<String> command, Path workingDir, GitHubRepoRef ref)
            throws IOException, InterruptedException {

        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workingDir.toFile())
                .redirectErrorStream(true);
        // Refuse interactive credential prompts: without this a private repo with
        // a bad token blocks forever waiting for a username on stdin.
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_ASKPASS", "echo");

        Process process = builder.start();
        String output;
        try (var stream = process.getInputStream()) {
            output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        if (!process.waitFor(properties.cloneTimeout().toSeconds(), TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new ExternalServiceException("git",
                    "Cloning " + ref.fullName() + " exceeded " + properties.cloneTimeout(), null);
        }
        if (process.exitValue() != 0) {
            throw new ExternalServiceException("git",
                    "git " + command.get(1) + " failed for " + ref.fullName() + ": " + redact(output.trim()), null);
        }
        return output;
    }

    /** Strips any embedded credential before output reaches a log or an error body. */
    private static String redact(String text) {
        return text.replaceAll("https://[^@\\s]+@", "https://***@");
    }

    private static String shortSha(String sha) {
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (AccessDeniedException denied) {
                    // git marks pack and idx files read-only, and on Windows the
                    // read-only attribute makes delete fail outright rather than
                    // being an advisory permission bit. Clear it and retry once.
                    try {
                        File file = path.toFile();
                        if (file.setWritable(true, false)) {
                            Files.deleteIfExists(path);
                            return;
                        }
                        throw new IllegalStateException("Could not delete " + path, denied);
                    } catch (IOException retryFailed) {
                        throw new IllegalStateException("Could not delete " + path, retryFailed);
                    }
                } catch (IOException ex) {
                    throw new IllegalStateException("Could not delete " + path, ex);
                }
            });
        }
    }
}
