package com.projectanalyser.chat;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileSummary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pulls {@code path:line} references out of an answer and verifies each one.
 *
 * Two things make this worth a class rather than a regex at the call site.
 *
 * <p><strong>Verification.</strong> A model that has read four files will
 * occasionally cite a fifth that sounds plausible, and the resulting link opens
 * a 404 in the UI - which reads as the whole answer being fabricated. Every
 * candidate here is matched against the indexed file list, by full path or by an
 * unambiguous filename suffix, and anything that does not resolve is dropped.
 *
 * <p><strong>Line clamping.</strong> A line number past the end of the file is a
 * real and frequent failure - the model adds up a range wrongly - and clamping
 * it to the file's length turns a broken link into one that opens near the right
 * place. That is not merely cosmetic: being off by ten lines is recoverable for
 * a reader, and a dead link is not.
 */
@Component
public class CitationExtractor {

    /**
     * Matches "src/main/java/Foo.java:120-145", ":120" and the parenthesised and
     * backticked forms models produce. The extension is required: without it the
     * pattern matches every "Something: 12" in ordinary prose.
     */
    private static final Pattern REFERENCE = Pattern.compile(
            "(?<path>[A-Za-z0-9_][A-Za-z0-9_./+-]*\\.[A-Za-z0-9]{1,12})"
                    + ":(?<start>\\d{1,6})"
                    + "(?:\\s*[-–]\\s*(?<end>\\d{1,6}))?");

    /** Beyond this an answer is not citing, it is dumping. */
    private static final int MAX_CITATIONS = 24;

    private final CodeQueryStore code;

    public CitationExtractor(CodeQueryStore code) {
        this.code = code;
    }

    public List<Citation> extract(long repositoryId, String answer, List<String> toolCitations) {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        List<SourceFileSummary> files = code.listFiles(repositoryId);
        Map<String, SourceFileSummary> byPath = files.stream()
                .collect(Collectors.toMap(SourceFileSummary::path, file -> file, (a, b) -> a));

        // Filenames that occur exactly once can be resolved from a bare mention;
        // ones that occur twice cannot be resolved safely at all, so they are
        // excluded rather than guessed.
        Map<String, SourceFileSummary> byUniqueName = new LinkedHashMap<>();
        Set<String> ambiguous = new java.util.HashSet<>();
        for (SourceFileSummary file : files) {
            String name = fileName(file.path()).toLowerCase(Locale.ROOT);
            if (byUniqueName.putIfAbsent(name, file) != null) {
                ambiguous.add(name);
            }
        }
        ambiguous.forEach(byUniqueName::remove);

        Map<String, Citation> found = new LinkedHashMap<>();
        collect(answer, byPath, byUniqueName, found);

        // Tool results contribute the ranges the model actually looked at. They
        // are added after the prose so an explicit citation always wins, and they
        // keep an answer linkable even when the model forgot to cite at all.
        for (String reference : toolCitations) {
            collect(reference, byPath, byUniqueName, found);
        }
        return found.values().stream().limit(MAX_CITATIONS).toList();
    }

    private void collect(String text,
                         Map<String, SourceFileSummary> byPath,
                         Map<String, SourceFileSummary> byUniqueName,
                         Map<String, Citation> into) {
        Matcher matcher = REFERENCE.matcher(text);
        List<Citation> candidates = new ArrayList<>();

        while (matcher.find()) {
            String rawPath = matcher.group("path");
            SourceFileSummary file = byPath.get(rawPath);
            if (file == null) {
                file = byUniqueName.get(fileName(rawPath).toLowerCase(Locale.ROOT));
            }
            if (file == null) {
                // Cited a file that is not in this repository. Dropped silently:
                // the prose still says what it says, and a link that opens nothing
                // would make a partly-right answer look entirely wrong.
                continue;
            }
            int maxLine = Math.max(1, file.loc());
            int start = Math.min(Integer.parseInt(matcher.group("start")), maxLine);
            String rawEnd = matcher.group("end");
            Integer end = rawEnd == null ? null : Math.min(Integer.parseInt(rawEnd), maxLine);

            candidates.add(Citation.of(file.path(), start, end));
        }
        candidates.forEach(citation -> into.putIfAbsent(citation.label(), citation));
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
