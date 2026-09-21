package com.projectanalyser.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Walks a checkout and decides what is worth indexing.
 *
 * Note there is no .gitignore handling here, and that is deliberate rather than
 * an omission: a clone only ever contains committed files, so anything
 * .gitignore excludes was never checked out in the first place.
 *
 * Every exclusion is counted and reported back to the user. A tool that silently
 * drops half a codebase and then answers questions about it is worse than one
 * that indexes nothing, because you cannot tell which case you are in.
 */
@Component
public class FileScanner {

    private static final Logger log = LoggerFactory.getLogger(FileScanner.class);

    private static final Set<String> EXCLUDED_DIRECTORIES = Set.of(
            ".git", ".github", ".gradle", ".idea", ".vscode", ".venv", "venv",
            "node_modules", "bower_components", "vendor", "target", "build", "dist",
            "out", "bin", "obj", "__pycache__", ".pytest_cache", ".mypy_cache",
            ".next", ".nuxt", ".svelte-kit", "coverage", ".terraform");

    private static final Set<String> EXCLUDED_FILENAMES = Set.of(
            "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "bun.lockb",
            "gradle.lockfile", "poetry.lock", "Pipfile.lock", "composer.lock",
            "Cargo.lock", "go.sum", "gradlew", "gradlew.bat", "mvnw", "mvnw.cmd");

    private static final Map<String, String> LANGUAGE_BY_EXTENSION = languageMap();

    public record ScanResult(List<ScannedFile> files, Map<String, Integer> skipped) {

        /** One line the UI can show without the user opening anything. */
        public String skippedSummary() {
            if (skipped.isEmpty()) {
                return null;
            }
            return skipped.entrySet().stream()
                    .map(entry -> entry.getValue() + " " + entry.getKey())
                    .reduce((a, b) -> a + ", " + b)
                    .orElse(null);
        }
    }

    private final IngestionProperties properties;

    public FileScanner(IngestionProperties properties) {
        this.properties = properties;
    }

    public ScanResult scan(Path root) throws IOException {
        List<ScannedFile> accepted = new ArrayList<>();
        Map<String, Integer> skipped = new LinkedHashMap<>();

        List<Path> candidates;
        try (var paths = Files.walk(root)) {
            candidates = paths.filter(Files::isRegularFile).toList();
        }

        {
            for (Path path : candidates) {
                Path relative = root.relativize(path);
                String relativePath = relative.toString().replace('\\', '/');

                if (isInExcludedDirectory(relative)) {
                    continue; // Not counted: vendor noise is not "skipped source".
                }
                if (EXCLUDED_FILENAMES.contains(path.getFileName().toString())) {
                    count(skipped, "lockfiles or wrappers");
                    continue;
                }
                if (isMinified(relativePath)) {
                    count(skipped, "minified bundles");
                    continue;
                }

                String language = languageOf(relativePath);
                if (language == null) {
                    continue; // Unknown extension: not a skip, just not source we index.
                }

                long size = Files.size(path);
                if (size > properties.maxFileBytes()) {
                    count(skipped, "files over " + (properties.maxFileBytes() / 1024) + " KB");
                    continue;
                }

                byte[] bytes = Files.readAllBytes(path);
                if (isBinary(bytes)) {
                    // Sniffing bytes rather than trusting the extension: a .java
                    // file containing a compiled blob is still binary.
                    count(skipped, "binary files");
                    continue;
                }

                String content = new String(bytes, StandardCharsets.UTF_8);
                int loc = countLines(content);
                if (loc > properties.maxFileLines()) {
                    count(skipped, "files over " + properties.maxFileLines() + " lines");
                    continue;
                }

                accepted.add(new ScannedFile(
                        path, relativePath, language, content, loc, size,
                        sha256(bytes), isTestPath(relativePath)));

                if (accepted.size() > properties.maxFiles()) {
                    throw new IllegalStateException(
                            "Repository exceeds the " + properties.maxFiles() + " file limit for indexing.");
                }
            }
        }

        log.info("Scanned {}: {} files accepted, skipped {}", root, accepted.size(), skipped);
        return new ScanResult(accepted, skipped);
    }

    private static boolean isInExcludedDirectory(Path relative) {
        for (Path segment : relative) {
            if (EXCLUDED_DIRECTORIES.contains(segment.toString())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMinified(String path) {
        return path.endsWith(".min.js") || path.endsWith(".min.css")
                || path.endsWith(".bundle.js") || path.endsWith(".map");
    }

    private static boolean isTestPath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.contains("/test/") || lower.contains("/tests/") || lower.contains("/spec/")
                || lower.endsWith("test.java") || lower.endsWith("tests.java")
                || lower.endsWith(".test.ts") || lower.endsWith(".test.tsx")
                || lower.endsWith(".spec.ts") || lower.endsWith(".spec.tsx")
                || lower.startsWith("test_") || lower.contains("/test_");
    }

    /**
     * A NUL byte in the first 8 KB is the same heuristic git itself uses, and it
     * is right far more often than extension matching.
     */
    private static boolean isBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, 8192);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static int countLines(String content) {
        if (content.isEmpty()) {
            return 0;
        }
        int lines = 1;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    private static String languageOf(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return null;
        }
        return LANGUAGE_BY_EXTENSION.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by every JVM", ex);
        }
    }

    private static void count(Map<String, Integer> counters, String reason) {
        counters.merge(reason, 1, Integer::sum);
    }

    private static Map<String, String> languageMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("java", "java");
        map.put("kt", "kotlin");
        map.put("kts", "kotlin");
        map.put("groovy", "groovy");
        map.put("scala", "scala");
        map.put("ts", "typescript");
        map.put("tsx", "tsx");
        map.put("js", "javascript");
        map.put("jsx", "javascript");
        map.put("mjs", "javascript");
        map.put("cjs", "javascript");
        map.put("py", "python");
        map.put("go", "go");
        map.put("rs", "rust");
        map.put("rb", "ruby");
        map.put("php", "php");
        map.put("cs", "c_sharp");
        map.put("c", "c");
        map.put("h", "c");
        map.put("cpp", "cpp");
        map.put("cc", "cpp");
        map.put("hpp", "cpp");
        map.put("swift", "swift");
        map.put("sql", "sql");
        map.put("sh", "bash");
        map.put("bash", "bash");
        map.put("yaml", "yaml");
        map.put("yml", "yaml");
        map.put("json", "json");
        map.put("xml", "xml");
        map.put("html", "html");
        map.put("css", "css");
        map.put("scss", "css");
        map.put("md", "markdown");
        map.put("gradle", "groovy");
        map.put("properties", "properties");
        map.put("tf", "hcl");
        map.put("dockerfile", "dockerfile");
        return Map.copyOf(map);
    }
}
