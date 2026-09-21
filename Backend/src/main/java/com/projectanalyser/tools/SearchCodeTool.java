package com.projectanalyser.tools;

import com.projectanalyser.code.ChunkHit;
import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.Globs;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.retrieval.QueryTerms;
import com.projectanalyser.retrieval.RetrievalResult;
import com.projectanalyser.retrieval.RetrievalService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Two searches behind one tool: hybrid semantic, and exact regex.
 *
 * Both modes are needed and neither substitutes for the other. "where do we
 * validate an email address" is a semantic question that no regex answers;
 * "SQLGrammarException" is a literal that embeddings dilute into a cloud of
 * vaguely database-flavoured chunks. Giving the model one tool with a mode flag
 * rather than two tools keeps the decision explicit in the trace - you can read
 * back which kind of question it thought it was asking.
 */
@Component
public class SearchCodeTool implements CodeTool {

    private static final int MAX_PATTERN_LENGTH = 200;
    /** Files scanned per regex search when no literal narrows the candidate set. */
    private static final int MAX_SCANNED_FILES = 1500;
    private static final int MAX_MATCH_LINE_CHARS = 300;

    private final RetrievalService retrieval;
    private final CodeQueryStore code;

    public SearchCodeTool(RetrievalService retrieval, CodeQueryStore code) {
        this.retrieval = retrieval;
        this.code = code;
    }

    @Override
    public String name() {
        return "search_code";
    }

    @Override
    public String description() {
        return """
                Search the repository.
                mode="semantic" (the default) finds code by meaning - use it for questions
                about behaviour, such as "how are passwords hashed". It combines vector,
                full-text and symbol search.
                mode="regex" matches the text exactly - use it for identifiers, error
                strings, annotations and config keys, where the literal must appear.
                path_glob narrows either mode, e.g. "src/**/*.java" or "**/*test*".""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of(
                "query", Map.of("type", "string",
                        "description", "Natural-language question, or a regular expression when mode=regex."),
                "mode", Map.of("type", "string",
                        "enum", List.of("semantic", "regex"),
                        "description", "How to interpret query. Defaults to semantic."),
                "path_glob", Map.of("type", "string",
                        "description", "Optional glob restricting which paths may match."),
                "k", Map.of("type", "integer",
                        "description", "Maximum results. Default 8, maximum 25."));
    }

    @Override
    public List<String> required() {
        return List.of("query");
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        String query = args.requireString("query");
        String mode = args.enumeration("mode", "semantic", "semantic", "regex");
        int k = args.intOr("k", 8, 1, 25);
        Pattern pathFilter = Globs.compile(args.optionalString("path_glob", null));

        return mode.equals("regex")
                ? regexSearch(context, query, pathFilter, k)
                : semanticSearch(context, query, pathFilter, k);
    }

    /* ------------------------------------------------------------ semantic */

    private ToolOutput semanticSearch(ToolContext context, String query, Pattern pathFilter, int k) {
        // Over-fetch when a path filter is in play: filtering after retrieval
        // would otherwise return two results for a query that has twenty.
        int fetch = pathFilter == null ? k : Math.min(k * 4, 60);
        RetrievalResult result = retrieval.retrieve(context.repositoryId(), query, fetch);

        List<ChunkHit> hits = result.chunks().stream()
                .filter(hit -> Globs.matches(pathFilter, hit.path()))
                .limit(k)
                .toList();

        if (hits.isEmpty()) {
            return ToolOutput.failed(noResults(query, pathFilter, result));
        }

        StringBuilder out = new StringBuilder();
        out.append(hits.size()).append(" result(s) for: ").append(query).append('\n');
        if (result.degraded()) {
            out.append("note: ").append(result.degradedReason()).append('\n');
        }
        List<String> citations = new ArrayList<>(hits.size());

        for (ChunkHit hit : hits) {
            out.append('\n').append(hit.citation());
            if (hit.symbolName() != null) {
                out.append("  in ").append(hit.symbolName());
            }
            out.append('\n').append(UntrustedContent.fence(hit.citation(), hit.content())).append('\n');
            citations.add(hit.citation());
        }
        return ToolOutput.ok(out.toString(), citations);
    }

    /* --------------------------------------------------------------- regex */

    private ToolOutput regexSearch(ToolContext context, String rawPattern, Pattern pathFilter, int k) {
        if (rawPattern.length() > MAX_PATTERN_LENGTH) {
            return ToolOutput.failed("That pattern is too long. Search for a shorter distinctive fragment.");
        }
        Pattern pattern;
        try {
            pattern = Pattern.compile(rawPattern);
        } catch (PatternSyntaxException ex) {
            // Handed back rather than thrown: the model wrote the pattern and is
            // perfectly capable of writing a valid one once it knows what broke.
            return ToolOutput.failed("Invalid regular expression: " + ex.getDescription()
                    + ". Escape any literal ( ) [ ] . * + ? characters, or search for a plain substring.");
        }

        // Any match must contain the pattern's longest required literal, so that
        // literal narrows the scan inside Postgres instead of in Java.
        String literal = QueryTerms.longestLiteral(rawPattern);
        List<SourceFileContent> candidates =
                code.filesContaining(context.repositoryId(), literal, MAX_SCANNED_FILES);

        List<String> lines = new ArrayList<>();
        List<String> citations = new ArrayList<>();
        int matchedFiles = 0;

        for (SourceFileContent file : candidates) {
            if (!Globs.matches(pathFilter, file.path())) {
                continue;
            }
            boolean fileMatched = false;
            String[] fileLines = file.content().split("\n", -1);
            for (int i = 0; i < fileLines.length && lines.size() < k; i++) {
                if (!pattern.matcher(fileLines[i]).find()) {
                    continue;
                }
                fileMatched = true;
                String text = fileLines[i].strip();
                if (text.length() > MAX_MATCH_LINE_CHARS) {
                    text = text.substring(0, MAX_MATCH_LINE_CHARS) + " ...";
                }
                lines.add(file.path() + ":" + (i + 1) + "\t" + text);
                citations.add(file.path() + ":" + (i + 1));
            }
            if (fileMatched) {
                matchedFiles++;
            }
            if (lines.size() >= k) {
                break;
            }
        }

        if (lines.isEmpty()) {
            return ToolOutput.failed(("No line matches /%s/%s. The identifier may be spelled differently, or "
                    + "live in a file that was not indexed. Try mode=\"semantic\", or a shorter fragment.")
                    .formatted(rawPattern, pathFilter == null ? "" : " under that path filter"));
        }

        String header = "%d matching line(s) across %d file(s) for /%s/%s\n"
                .formatted(lines.size(), matchedFiles, rawPattern,
                        lines.size() >= k ? " (truncated at k)" : "");
        return ToolOutput.ok(
                header + UntrustedContent.fence("regex matches", String.join("\n", lines)),
                citations);
    }

    private static String noResults(String query, Pattern pathFilter, RetrievalResult result) {
        if (result.degraded()) {
            return "No results for: " + query + ". " + result.degradedReason();
        }
        return pathFilter != null
                ? "No results for: " + query + " under that path filter. Try again without path_glob."
                : "No results for: " + query + ". Try different wording, or mode=\"regex\" "
                        + "if you are looking for an exact identifier.";
    }

    @Override
    public String summarise(Map<String, Object> input) {
        return new ToolArgs(input).optionalString("query", "");
    }
}
