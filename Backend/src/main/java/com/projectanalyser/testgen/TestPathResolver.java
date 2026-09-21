package com.projectanalyser.testgen;

import com.projectanalyser.code.SourceFileSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Decides where a generated test file should live.
 *
 * <p>Ecosystems disagree completely - Maven wants
 * {@code src/test/java/...Test.java}, a React project might want
 * {@code Button.test.tsx} beside the component or
 * {@code __tests__/Button.test.tsx} beneath it, Django wants
 * {@code tests/test_thing.py} - and within an ecosystem, projects disagree too.
 *
 * <p>So the convention is <strong>learned from the repository</strong> wherever
 * it has tests to learn from, and only falls back to the ecosystem default when
 * it has none. A generated file dropped in the wrong place is one the test
 * runner will not collect, which makes it worse than useless: it looks like
 * work that was done.
 */
@Component
public class TestPathResolver {

    private static final Logger log = LoggerFactory.getLogger(TestPathResolver.class);

    /**
     * @param path        where the generated test should go
     * @param convention  a human-readable note on why, shown with the result
     * @param learned     true when the layout came from the project's own tests
     */
    public record Resolution(String path, String convention, boolean learned) {}

    public Resolution resolve(String targetPath, FrameworkProfile profile,
                              List<SourceFileSummary> allFiles) {

        List<String> existingTests = allFiles.stream()
                .filter(SourceFileSummary::isTest)
                .map(SourceFileSummary::path)
                .toList();

        Optional<Resolution> learned = learnFrom(targetPath, existingTests);
        if (learned.isPresent()) {
            return learned.get();
        }
        return byConvention(targetPath, profile);
    }

    /* ------------------------------------------------------------- learning */

    /**
     * Infers the layout from a test that already exists.
     *
     * Two shapes cover nearly everything in practice: a parallel test tree
     * ({@code src/main/java/...} mirrored at {@code src/test/java/...}) and
     * co-location ({@code Button.tsx} beside {@code Button.test.tsx}). Whichever
     * the repository demonstrates more often wins.
     */
    private Optional<Resolution> learnFrom(String targetPath, List<String> existingTests) {
        if (existingTests.isEmpty()) {
            return Optional.empty();
        }
        String extension = extensionOf(targetPath);

        // Only tests in the same language can teach anything about this file.
        List<String> sameLanguage = existingTests.stream()
                .filter(path -> extensionOf(path).equals(extension))
                .toList();
        if (sameLanguage.isEmpty()) {
            return Optional.empty();
        }

        String suffix = commonSuffix(sameLanguage, extension);

        // A parallel tree: src/main/java -> src/test/java, app/ -> tests/
        for (String[] pair : new String[][]{
                {"src/main/java/", "src/test/java/"},
                {"src/main/kotlin/", "src/test/kotlin/"},
                {"src/main/", "src/test/"},
                {"src/", "test/"},
                {"src/", "tests/"},
                {"app/", "tests/"},
                {"lib/", "test/"}}) {

            if (targetPath.startsWith(pair[0])
                    && sameLanguage.stream().anyMatch(path -> path.startsWith(pair[1]))) {
                String relative = targetPath.substring(pair[0].length());
                String path = pair[1] + withSuffix(relative, suffix, extension);
                return Optional.of(new Resolution(path,
                        "mirrors " + pair[1] + ", as the project's existing tests do", true));
            }
        }

        // Co-location: a test sitting in the same directory as its subject.
        boolean colocated = sameLanguage.stream()
                .anyMatch(path -> !path.startsWith("test") && !path.contains("/__tests__/")
                        && !path.startsWith("src/test"));
        if (colocated) {
            return Optional.of(new Resolution(withSuffix(targetPath, suffix, extension),
                    "sits beside the file it tests, as the project's existing tests do", true));
        }

        // A __tests__ directory beside the subject.
        if (sameLanguage.stream().anyMatch(path -> path.contains("/__tests__/"))) {
            String directory = directoryOf(targetPath);
            String name = fileName(targetPath);
            return Optional.of(new Resolution(
                    directory + "__tests__/" + withSuffix(name, suffix, extension),
                    "uses a __tests__ directory, as the project's existing tests do", true));
        }
        return Optional.empty();
    }

    /**
     * The naming the project uses: {@code .test.}, {@code .spec.}, a
     * {@code Test} suffix, a {@code test_} prefix.
     *
     * Read off the existing tests rather than assumed, because getting it wrong
     * means the runner's glob does not match and the file is silently never run.
     */
    private static String commonSuffix(List<String> tests, String extension) {
        String dotted = "." + extension;
        long spec = tests.stream().filter(path -> path.endsWith(".spec" + dotted)).count();
        long test = tests.stream().filter(path -> path.endsWith(".test" + dotted)).count();
        long suffixed = tests.stream().filter(path -> path.endsWith("Test" + dotted)
                || path.endsWith("Tests" + dotted)).count();
        long prefixed = tests.stream().filter(path -> fileName(path).startsWith("test_")).count();

        long best = Math.max(Math.max(spec, test), Math.max(suffixed, prefixed));
        if (best == 0) {
            return "";
        }
        if (best == spec) return ".spec";
        if (best == test) return ".test";
        if (best == prefixed) return "prefix:test_";
        return tests.stream().anyMatch(path -> path.endsWith("Tests" + dotted)) ? "Tests" : "Test";
    }

    private static String withSuffix(String path, String suffix, String extension) {
        String withoutExtension = path.endsWith("." + extension)
                ? path.substring(0, path.length() - extension.length() - 1)
                : path;

        if (suffix.startsWith("prefix:")) {
            String marker = suffix.substring("prefix:".length());
            return directoryOf(withoutExtension) + marker
                    + fileName(withoutExtension) + "." + extension;
        }
        if (suffix.isEmpty()) {
            return withoutExtension + ".test." + extension;
        }
        return withoutExtension + suffix + "." + extension;
    }

    /* ----------------------------------------------------------- fallbacks */

    /** No tests to learn from, so use what the ecosystem does by default. */
    private Resolution byConvention(String targetPath, FrameworkProfile profile) {
        String extension = extensionOf(targetPath);
        String language = profile.language();

        Resolution resolution = switch (language) {
            case "java", "kotlin" -> {
                String testRoot = language.equals("java") ? "src/test/java/" : "src/test/kotlin/";
                String sourceRoot = language.equals("java") ? "src/main/java/" : "src/main/kotlin/";
                String relative = targetPath.startsWith(sourceRoot)
                        ? targetPath.substring(sourceRoot.length())
                        : fileName(targetPath);
                yield new Resolution(testRoot + stripExtension(relative, extension) + "Test." + extension,
                        "Maven and Gradle standard layout", false);
            }
            case "python" -> new Resolution(
                    "tests/test_" + stripExtension(fileName(targetPath), extension) + "." + extension,
                    "pytest discovers tests/test_*.py", false);
            case "csharp" -> new Resolution(
                    "tests/" + stripExtension(fileName(targetPath), extension) + "Tests." + extension,
                    ".NET convention is a parallel test project", false);
            case "php" -> new Resolution(
                    "tests/Unit/" + stripExtension(fileName(targetPath), extension) + "Test." + extension,
                    "PHPUnit discovers tests/**/*Test.php", false);
            case "ruby" -> new Resolution(
                    "spec/" + stripExtension(fileName(targetPath), extension) + "_spec." + extension,
                    "RSpec discovers spec/**/*_spec.rb", false);
            case "go" -> new Resolution(
                    stripExtension(targetPath, extension) + "_test." + extension,
                    "Go requires _test.go beside the file it tests", false);
            default -> new Resolution(
                    stripExtension(targetPath, extension) + ".test." + extension,
                    "co-located, the common JavaScript and TypeScript default", false);
        };

        log.debug("No existing tests to learn from; using the {} default for {}", language, targetPath);
        return resolution;
    }

    /* ------------------------------------------------------------- helpers */

    private static String stripExtension(String path, String extension) {
        return path.endsWith("." + extension)
                ? path.substring(0, path.length() - extension.length() - 1)
                : path;
    }

    private static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String extensionOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
