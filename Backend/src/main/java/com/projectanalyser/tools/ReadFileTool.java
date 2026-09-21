package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileContent;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads indexed file text, line-numbered.
 *
 * Line numbers are prepended rather than left to the model to count, because the
 * citations in the answer are only as good as the line numbers behind them and a
 * model counting newlines is reliably off by a few. With numbers in the text, a
 * citation is a copy rather than a calculation.
 */
@Component
public class ReadFileTool implements CodeTool {

    /**
     * Whole-file ceiling. A file longer than this is returned head-first with a
     * note naming the range that was cut, so the model knows to ask for the rest
     * by line range instead of silently reasoning about a file it only half saw.
     */
    private static final int DEFAULT_MAX_LINES = 400;
    private static final int HARD_MAX_LINES = 1200;

    private final CodeQueryStore code;

    public ReadFileTool(CodeQueryStore code) {
        this.code = code;
    }

    @Override
    public String name() {
        return "read_file";
    }

    @Override
    public String description() {
        return """
                Read the contents of one indexed file, with line numbers.
                Use start_line and end_line to read part of a large file; omit both to read
                from the beginning. Paths are repository-relative, e.g.
                src/main/java/org/example/OwnerController.java. A bare filename is accepted
                when it is unambiguous.""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of(
                "path", Map.of("type", "string",
                        "description", "Repository-relative path to the file."),
                "start_line", Map.of("type", "integer",
                        "description", "First line to return, 1-based. Optional."),
                "end_line", Map.of("type", "integer",
                        "description", "Last line to return, inclusive. Optional."));
    }

    @Override
    public List<String> required() {
        return List.of("path");
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        RepoPath path = RepoPath.of(args.requireString("path"));

        Optional<SourceFileContent> found = code.readFile(context.repositoryId(), path);
        if (found.isEmpty()) {
            return PathResolution.suggest(code, context, path, "read_file");
        }
        SourceFileContent file = found.get();
        String[] lines = file.content().split("\n", -1);

        int from = Math.clamp(args.intOr("start_line", 1, 1, Integer.MAX_VALUE), 1, Math.max(1, lines.length));
        Integer requestedEnd = args.optionalInt("end_line");
        int to = requestedEnd == null
                ? Math.min(lines.length, from + DEFAULT_MAX_LINES - 1)
                : Math.clamp(requestedEnd, from, lines.length);

        // A range the model asked for is still capped: an explicit 1-50000 must
        // not be able to blow the context window on one call.
        to = Math.min(to, from + HARD_MAX_LINES - 1);

        StringBuilder body = new StringBuilder((to - from + 1) * 60);
        for (int line = from; line <= to && line <= lines.length; line++) {
            body.append(line).append('\t').append(lines[line - 1]).append('\n');
        }

        StringBuilder header = new StringBuilder();
        header.append(file.path()).append("  (").append(file.language() == null ? "text" : file.language())
                .append(", ").append(lines.length).append(" lines)\n")
                .append("showing lines ").append(from).append('-').append(to);
        if (to < lines.length) {
            header.append(" of ").append(lines.length)
                    .append(" - call read_file again with start_line=").append(to + 1)
                    .append(" for the rest");
        }

        return ToolOutput.ok(
                header + "\n" + UntrustedContent.fence(file.path(), body.toString()),
                List.of(file.path() + ":" + from + "-" + to));
    }

    @Override
    public String summarise(Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        String path = args.optionalString("path", "");
        Integer start = args.optionalInt("start_line");
        return start == null ? path : path + ":" + start;
    }
}
