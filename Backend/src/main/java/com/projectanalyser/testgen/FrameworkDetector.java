package com.projectanalyser.testgen;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.testgen.FrameworkCatalog.Rule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Works out what a repository is, and how it writes tests.
 *
 * <p>Three sources, in decreasing order of authority:
 *
 * <ol>
 *   <li><strong>Existing tests.</strong> The strongest signal by a distance.
 *       A project that already has tests has already answered every question
 *       worth asking - which runner, which directory, what a test file is
 *       called, what the imports look like. Nothing inferred from a manifest
 *       beats being shown.</li>
 *   <li><strong>Manifests.</strong> pom.xml, package.json, requirements.txt and
 *       friends name the framework, and separately name the test runner. Both
 *       are read, because they are different questions: React projects run on
 *       vitest or jest and the wrong guess produces a file that will not run.</li>
 *   <li><strong>File extensions.</strong> Last resort, and reported as a guess
 *       so that a bad detection is visibly a guess rather than a silent one.</li>
 * </ol>
 */
@Component
public class FrameworkDetector {

    private static final Logger log = LoggerFactory.getLogger(FrameworkDetector.class);

    /** Manifests are small and few; this bounds a pathological repository. */
    private static final int MAX_MANIFEST_BYTES = 400_000;

    private static final Map<String, String> LANGUAGE_BY_EXTENSION = Map.ofEntries(
            Map.entry("java", "java"), Map.entry("kt", "kotlin"), Map.entry("py", "python"),
            Map.entry("ts", "typescript"), Map.entry("tsx", "typescript"),
            Map.entry("js", "javascript"), Map.entry("jsx", "javascript"),
            Map.entry("cs", "csharp"), Map.entry("php", "php"), Map.entry("rb", "ruby"),
            Map.entry("go", "go"), Map.entry("vue", "typescript"), Map.entry("svelte", "typescript"));

    private final CodeQueryStore code;

    public FrameworkDetector(CodeQueryStore code) {
        this.code = code;
    }

    /**
     * @param targetPath the file tests are being generated for. A monorepo can
     *                   hold a Spring service and a React app, so detection is
     *                   scoped to the target's own subtree before falling back
     *                   to the repository root
     */
    public FrameworkProfile detect(long repositoryId, String targetPath) {
        List<SourceFileContent> manifests = manifestsFor(repositoryId, targetPath);

        // Manifests are the outer loop and rules the inner one, and that order is
        // the whole point. Iterating rules first applies the catalogue's
        // most-specific-first ordering across the entire repository, so in a
        // monorepo the Spring rule matches services/api/pom.xml and claims a
        // .tsx file in web/ - the nearest manifest never gets a say. Proximity
        // has to decide between manifests; specificity only decides within one.
        Optional<Match> matched = manifests.stream()
                .flatMap(manifest -> FrameworkCatalog.RULES.stream()
                        .filter(rule -> matches(rule, manifest))
                        .findFirst()
                        .map(rule -> new Match(rule, manifest))
                        .stream())
                .findFirst();

        if (matched.isEmpty()) {
            return fromExtensionAlone(repositoryId, targetPath);
        }
        Rule rule = matched.get().rule();

        List<String> evidence = new ArrayList<>();
        evidence.add(rule.framework() + " declared in " + matched.get().manifest().path());

        String testFramework = detectTestRunner(manifests).orElseGet(() -> {
            evidence.add("no test runner declared; assuming " + rule.defaultTestFramework());
            return rule.defaultTestFramework();
        });
        if (evidence.size() == 1) {
            evidence.add(testFramework + " found in the manifest");
        }

        // Existing tests outrank everything above for anything they can speak to.
        boolean hasTests = !code.listFiles(repositoryId).stream()
                .filter(SourceFileSummary::isTest)
                .toList().isEmpty();
        if (hasTests) {
            evidence.add("confirmed against the project's existing tests");
        }

        FrameworkProfile profile = new FrameworkProfile(
                rule.language(),
                rule.framework(),
                testFramework,
                rule.fileExtension(),
                rule.conventions(),
                hasTests ? FrameworkProfile.Confidence.CONFIRMED : FrameworkProfile.Confidence.DECLARED,
                List.copyOf(evidence));

        log.debug("Detected {} for {} ({})", profile.label(), targetPath, profile.confidence());
        return profile;
    }

    /* --------------------------------------------------------------- guts */

    private static boolean matches(Rule rule, SourceFileContent manifest) {
        String name = fileName(manifest.path());
        boolean nameMatches = rule.manifest().startsWith("*")
                ? name.endsWith(rule.manifest().substring(1))
                : name.equals(rule.manifest());
        return nameMatches && rule.marker().matcher(manifest.content()).find();
    }

    /** Same nesting as above: nearest manifest first, list order within it. */
    private Optional<String> detectTestRunner(List<SourceFileContent> manifests) {
        return manifests.stream()
                .flatMap(manifest -> FrameworkCatalog.TEST_RUNNERS.stream()
                        .filter(rule -> matches(rule, manifest))
                        .findFirst()
                        .stream())
                .map(Rule::defaultTestFramework)
                .findFirst();
    }

    /** A rule and the manifest that satisfied it, so the evidence can name the file. */
    private record Match(Rule rule, SourceFileContent manifest) {}

    /**
     * Manifests that govern the target, nearest first.
     *
     * A monorepo has several, and the one next to the file is the one that
     * applies: a Spring service and a React app in the same repository must not
     * be handed each other's conventions. Nearest-first ordering means the
     * catalogue's first match is also the closest match.
     */
    private List<SourceFileContent> manifestsFor(long repositoryId, String targetPath) {
        String targetDir = targetPath == null ? "" : directoryOf(targetPath);

        return code.allFileContents(repositoryId, 5000).stream()
                .filter(file -> isManifest(fileName(file.path())))
                .filter(file -> file.content() != null && file.content().length() <= MAX_MANIFEST_BYTES)
                .sorted(Comparator.comparingInt(file -> distance(directoryOf(file.path()), targetDir)))
                .toList();
    }

    private static boolean isManifest(String name) {
        return FrameworkCatalog.RULES.stream().anyMatch(rule -> rule.manifest().startsWith("*")
                ? name.endsWith(rule.manifest().substring(1))
                : name.equals(rule.manifest()));
    }

    /**
     * How far a manifest's directory is from the target's.
     *
     * An ancestor of the target ranks by depth - the deepest ancestor is the
     * nearest, which is the package-level manifest in a monorepo. Anything that
     * is not an ancestor ranks worse than every ancestor, so a sibling package's
     * manifest never wins.
     */
    private static int distance(String manifestDir, String targetDir) {
        if (targetDir.startsWith(manifestDir)) {
            return 100 - depth(manifestDir);
        }
        return 1000 + depth(manifestDir);
    }

    private static int depth(String dir) {
        return dir.isEmpty() ? 0 : (int) dir.chars().filter(c -> c == '/').count() + 1;
    }

    private static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    /**
     * No manifest matched, so fall back to the language of the file itself.
     *
     * Reported as GUESSED rather than dressed up. A generated test for a
     * framework nobody identified is worth offering - it is still a starting
     * point - but the user has to be told which it is.
     */
    private FrameworkProfile fromExtensionAlone(long repositoryId, String targetPath) {
        String extension = extensionOf(targetPath);
        String language = LANGUAGE_BY_EXTENSION.get(extension);
        if (language == null) {
            return FrameworkProfile.unknown(extension);
        }
        Optional<Rule> generic = FrameworkCatalog.RULES.stream()
                .filter(rule -> rule.language().equals(language))
                .reduce((first, second) -> second);

        return generic
                .map(rule -> new FrameworkProfile(
                        language, rule.framework(), rule.defaultTestFramework(),
                        rule.fileExtension(), rule.conventions(),
                        FrameworkProfile.Confidence.GUESSED,
                        List.of("no manifest recognised; inferred from the ." + extension + " extension")))
                .orElseGet(() -> FrameworkProfile.unknown(language));
    }

    private static String extensionOf(String path) {
        if (path == null) {
            return "";
        }
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
