package com.projectanalyser.code;

import com.projectanalyser.common.error.BadRequestException;

import java.util.Locale;

/**
 * A repository-relative path that has been proven safe to use as a lookup key.
 *
 * Architecture.md S8 requires every tool to canonicalise its path and assert it
 * resolves inside the repository root. This system has no root to resolve
 * against - the ingestion job deletes its checkout, and file text lives in
 * {@code source_files.content} (see V3__file_content.sql) - so the equivalent
 * guarantee is made in two parts, and both are needed:
 *
 * <ol>
 *   <li>this class normalises the string and rejects anything that could name
 *       something outside the repository - absolute paths, drive letters, UNC
 *       prefixes, {@code ..} segments, NUL bytes;</li>
 *   <li>every query that uses one is scoped by {@code repository_id}, so even a
 *       path that slipped through could only ever name a row belonging to the
 *       repository the caller already has access to.</li>
 * </ol>
 *
 * The second point is the stronger of the two, and it is why this is safer than
 * the filesystem version it replaces: there is no filesystem reachable from a
 * tool call at all, so there is no symlink, no TOCTOU window, and no way to
 * escape a root by racing it.
 */
public record RepoPath(String value) {

    private static final int MAX_LENGTH = 400;

    public RepoPath {
        if (value == null || value.isBlank()) {
            throw new BadRequestException("A file path is required.");
        }
    }

    /**
     * @throws BadRequestException if the path could name anything outside the repository
     */
    public static RepoPath of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("A file path is required.");
        }
        String path = raw.trim().replace('\\', '/');

        if (path.length() > MAX_LENGTH) {
            throw new BadRequestException("That path is implausibly long.");
        }
        if (path.indexOf('\0') >= 0) {
            throw new BadRequestException("Path contains an illegal character.");
        }
        // Absolute POSIX, UNC, and Windows drive-letter forms all name somewhere
        // the repository does not reach.
        if (path.startsWith("/") || path.startsWith("//")
                || (path.length() > 1 && path.charAt(1) == ':')) {
            throw new BadRequestException("Path must be relative to the repository root: " + raw);
        }

        // Leading "./" is noise the model emits often enough to be worth absorbing.
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        path = path.replaceAll("/{2,}", "/").replaceFirst("/$", "");

        for (String segment : path.split("/")) {
            if (segment.equals("..")) {
                throw new BadRequestException("Path may not traverse outside the repository: " + raw);
            }
        }
        if (path.isBlank()) {
            throw new BadRequestException("A file path is required.");
        }
        return new RepoPath(path);
    }

    /**
     * Normalises a directory prefix for listing. The empty string is valid and
     * means the repository root, which is the one case {@link #of} rejects.
     */
    public static String directory(String raw) {
        if (raw == null || raw.isBlank() || raw.equals(".") || raw.equals("/")) {
            return "";
        }
        return of(raw).value() + "/";
    }

    public String extension() {
        int slash = value.lastIndexOf('/');
        int dot = value.lastIndexOf('.');
        return dot > slash ? value.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    @Override
    public String toString() {
        return value;
    }
}
