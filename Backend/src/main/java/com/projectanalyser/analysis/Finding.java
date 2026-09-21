package com.projectanalyser.analysis;

import java.util.Locale;

/**
 * One thing worth a developer's attention, from any tool or from the model.
 *
 * @param source which tool produced it, kept so a reader can always tell a
 *               linter hit from a model's judgement. The plan requires the LLM
 *               findings to be visibly different in kind from the deterministic
 *               ones, and that is only checkable if they are labelled
 * @param fingerprint what deduplication compares. Several tools report the same
 *                    issue - semgrep and ruff both dislike a bare except - and
 *                    the same finding listed three times reads as three problems
 */
public record Finding(
        String path,
        int line,
        Severity severity,
        Category category,
        String source,
        String title,
        String description,
        String suggestion,
        String fingerprint
) {
    public enum Severity {
        CRITICAL, HIGH, MEDIUM, LOW, INFO;

        public static Severity parse(String raw) {
            if (raw == null) {
                return MEDIUM;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return MEDIUM;
            }
        }

        /** Weight used by the health score. Superlinear on purpose - see HealthScore. */
        public int weight() {
            return switch (this) {
                case CRITICAL -> 40;
                case HIGH -> 12;
                case MEDIUM -> 4;
                case LOW -> 1;
                case INFO -> 0;
            };
        }
    }

    public enum Category {
        SECURITY, PERFORMANCE, MAINTAINABILITY, CORRECTNESS, STYLE;

        public static Category parse(String raw) {
            if (raw == null) {
                return CORRECTNESS;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return CORRECTNESS;
            }
        }
    }

    /**
     * Builds the deduplication key.
     *
     * Path, line and a normalised title. Not the description, which varies in
     * wording between tools describing the same thing, and not the source, since
     * the whole point is to collapse the same issue found twice.
     */
    public static String fingerprintOf(String path, int line, String title) {
        String normalised = title == null ? "" : title.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .strip();
        return path + ":" + line + ":" + normalised;
    }

    public static Finding of(String path, int line, Severity severity, Category category,
                             String source, String title, String description, String suggestion) {
        return new Finding(path, Math.max(1, line), severity, category, source,
                title, description, suggestion, fingerprintOf(path, Math.max(1, line), title));
    }
}
