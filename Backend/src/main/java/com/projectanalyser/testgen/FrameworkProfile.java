package com.projectanalyser.testgen;

import java.util.List;

/**
 * What this repository is written in, and how it writes tests.
 *
 * <p>This is the difference between a generator that produces plausible-looking
 * test files and one that produces tests a project would actually accept. A
 * model asked to "write tests for this controller" with no framework context
 * writes generic JUnit against a hand-constructed object; told it is Spring Boot
 * with MockMvc available, it writes a {@code @WebMvcTest} that exercises the
 * routing, the binding and the status codes - which is what the file is for.
 *
 * @param framework     the application framework: spring-boot, react, django...
 * @param testFramework what the project tests <em>with</em>, which is a separate
 *                      question - a React project might be on vitest or jest,
 *                      and guessing wrong produces a file that will not run
 * @param conventions   framework-specific instructions for the prompt. The most
 *                      valuable field here, and the reason this is a record
 *                      rather than two strings
 * @param evidence      why this conclusion was reached, surfaced to the user so
 *                      a wrong detection is diagnosable rather than mysterious
 */
public record FrameworkProfile(
        String language,
        String framework,
        String testFramework,
        String fileExtension,
        String conventions,
        Confidence confidence,
        List<String> evidence
) {
    public enum Confidence {
        /** A manifest names the framework and existing tests confirm the style. */
        CONFIRMED,
        /** A manifest names it, but the project has no tests to confirm against. */
        DECLARED,
        /** Inferred from file extensions alone. Generation still runs, and says so. */
        GUESSED,
        /** Nothing recognisable. Generation is refused rather than guessed at. */
        UNKNOWN
    }

    public static FrameworkProfile unknown(String language) {
        return new FrameworkProfile(
                language == null ? "unknown" : language,
                "unknown", "unknown", "",
                "", Confidence.UNKNOWN, List.of());
    }

    public boolean isUsable() {
        return confidence != Confidence.UNKNOWN;
    }

    /** A short label for the UI: "Spring Boot · JUnit 5". */
    public String label() {
        return framework.equals(testFramework) ? framework : framework + " · " + testFramework;
    }
}
