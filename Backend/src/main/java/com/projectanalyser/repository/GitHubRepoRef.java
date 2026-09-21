package com.projectanalyser.repository;

import com.projectanalyser.common.error.BadRequestException;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A validated owner/name pair.
 *
 * Parsing lives in a value object so that no other layer ever handles a raw,
 * unvalidated URL. Everything downstream - the clone command, the GitHub API
 * call - receives something already known to be well formed, which removes a
 * whole class of injection concern from the shell-out in GitCloneService.
 */
public record GitHubRepoRef(String owner, String name) {

    /** GitHub's own rules: alphanumerics, hyphen, underscore, dot; no leading dot. */
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9_])?");

    public static GitHubRepoRef parse(String input) {
        if (input == null || input.isBlank()) {
            throw new BadRequestException("Repository URL is required.");
        }
        String cleaned = input.trim()
                .replaceFirst("(?i)^https?://(www\\.)?github\\.com/", "")
                .replaceFirst("(?i)^git@github\\.com:", "")
                .replaceFirst("(?i)\\.git$", "")
                .replaceFirst("/$", "");

        String[] parts = cleaned.split("/");
        if (parts.length != 2 || !SEGMENT.matcher(parts[0]).matches() || !SEGMENT.matcher(parts[1]).matches()) {
            throw new BadRequestException(
                    "Expected a GitHub repository URL such as https://github.com/owner/repository.");
        }
        return new GitHubRepoRef(parts[0], parts[1]);
    }

    public String fullName() {
        return owner + "/" + name;
    }

    /** Stable, filesystem-safe identifier used for the working directory. */
    public String slug() {
        return (owner + "-" + name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-");
    }

    public String httpsCloneUrl() {
        return "https://github.com/" + owner + "/" + name + ".git";
    }
}
